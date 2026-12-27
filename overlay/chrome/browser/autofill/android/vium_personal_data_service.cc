#include "chrome/browser/autofill/android/vium_personal_data_service.h"

#include <algorithm>
#include <deque>
#include <map>
#include <memory>
#include <string>
#include <utility>
#include <vector>

#include "base/check.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/functional/callback_helpers.h"
#include "base/i18n/icubridge/default_icu_locale.h"
#include "base/i18n/timezone.h"
#include "base/logging.h"
#include "base/memory/raw_ref.h"
#include "base/no_destructor.h"
#include "base/scoped_observation.h"
#include "base/sequence_checker.h"
#include "base/task/sequenced_task_runner.h"
#include "base/task/thread_pool.h"
#include "chrome/browser/autofill/android/autofill_image_fetcher_impl.h"
#include "chrome/browser/autofill/android/vium_personal_data_crypto.h"
#include "chrome/browser/history/android/vium_profile_history.h"
#include "chrome/browser/profiles/android/vium_profile_database.h"
#include "chrome/browser/profiles/android/vium_profile_preferences.h"
#include "components/autofill/core/browser/data_manager/autofill_ai/entity_data_manager.h"
#include "components/autofill/core/browser/data_manager/personal_data_manager.h"
#include "components/autofill/core/browser/data_manager/personal_data_manager_observer.h"
#include "components/autofill/core/common/autofill_prefs.h"
#include "components/autofill/core/browser/geo/autofill_country.h"
#include "components/autofill/core/browser/webdata/addresses/address_autofill_table.h"
#include "components/autofill/core/browser/webdata/autocomplete/autocomplete_table.h"
#include "components/autofill/core/browser/webdata/autocomplete/autocomplete_table_label_sensitive.h"
#include "components/autofill/core/browser/webdata/autofill_ai/entity_table.h"
#include "components/autofill/core/browser/webdata/autofill_sync_metadata_table.h"
#include "components/autofill/core/browser/webdata/autofill_webdata_service.h"
#include "components/autofill/core/browser/webdata/payments/payments_autofill_table.h"
#include "components/autofill/core/browser/webdata/valuables/valuables_table.h"
#include "components/browsing_data/core/autofill_counter_data.h"
#include "components/browsing_data/core/autofill_counter_text.h"
#include "components/os_crypt/async/browser/os_crypt_async.h"
#include "components/os_crypt/async/common/encryptor.h"
#include "components/prefs/pref_service.h"
#include "components/strike_database/strike_database.h"
#include "components/webdata/common/web_data_results.h"
#include "components/webdata/common/web_database_service.h"
#include "sql/init_status.h"

namespace vium {
namespace {

class LocalPersonalDataService : public autofill::PersonalDataManagerObserver {
 public:
  LocalPersonalDataService(
      const base::FilePath& directory,
      const base::android::JavaRef<jobject>& java_image_fetcher)
      : directory_(directory),
        prefs_(GetLocalProfilePreferences(directory)),
        crypt_(CreateLocalPersonalDataCrypt(directory)),
        image_fetcher_(java_image_fetcher) {
    auto ui_runner = base::SequencedTaskRunner::GetCurrentDefault();
    auto db_runner = base::ThreadPool::CreateSequencedTaskRunner(
        {base::MayBlock(), base::TaskPriority::USER_VISIBLE,
         base::TaskShutdownBehavior::BLOCK_SHUTDOWN});
    database_ = base::MakeRefCounted<WebDatabaseService>(
        directory.AppendASCII("Web Data"), ui_runner, std::move(db_runner));
    database_->AddTable(std::make_unique<autofill::AddressAutofillTable>());
    database_->AddTable(std::make_unique<autofill::AutocompleteTable>());
    database_->AddTable(
        std::make_unique<autofill::AutocompleteTableLabelSensitive>());
    database_->AddTable(std::make_unique<autofill::AutofillSyncMetadataTable>());
    database_->AddTable(std::make_unique<autofill::PaymentsAutofillTable>());
    database_->AddTable(std::make_unique<autofill::EntityTable>());
    database_->AddTable(std::make_unique<autofill::ValuablesTable>());

    webdata_ = base::MakeRefCounted<autofill::AutofillWebDataService>(
        database_, ui_runner);
    webdata_->Init(base::BindOnce(&LocalPersonalDataService::OnStorageFailure,
                                  base::Unretained(this)));

    strike_database_ = std::make_unique<strike_database::StrikeDatabase>(
        &GetLocalProfileDatabase(directory), directory);
    personal_data_ = std::make_unique<autofill::PersonalDataManager>(
        webdata_, nullptr, &prefs_.get(), nullptr,
        GetLocalHistoryService(directory), nullptr, strike_database_.get(),
        &image_fetcher_, base::i18n::GetDefaultIcuLocale(), std::string(),
        nullptr);
    observation_.Observe(personal_data_.get());
    crypt_->GetInstance(base::BindOnce(&LocalPersonalDataService::OnEncryptor,
                                       base::Unretained(this)));
  }

  autofill::PersonalDataManager& manager(
      const base::android::JavaRef<jobject>& java_image_fetcher) {
    image_fetcher_.SetLocalImageFetcher(java_image_fetcher);
    return *personal_data_;
  }

  autofill::EntityDataManager& entity_manager() {
    if (!entity_data_) {
      std::string country = base::CountryCodeForCurrentTimezone();
      if (country.empty()) {
        country = autofill::AutofillCountry::CountryCodeForLocale(
            base::i18n::GetDefaultIcuLocale());
      }
      entity_data_ = std::make_unique<autofill::EntityDataManager>(
          &prefs_.get(), nullptr, nullptr, webdata_,
          GetLocalHistoryService(directory_), nullptr, strike_database_.get(),
          autofill::GeoIpCountryCode(std::move(country)));
    }
    return *entity_data_;
  }

  void ClearData(base::Time begin,
                 base::Time end,
                 base::OnceCallback<void(bool)> done) {
    if (storage_failed_) {
      std::move(done).Run(false);
      return;
    }
    deletions_.push_back({begin, end, std::move(done)});
    ProcessNextDeletion();
  }

  void GetSummary(base::Time begin,
                  base::Time end,
                  base::OnceCallback<void(std::u16string)> done) {
    if (storage_failed_) {
      std::move(done).Run(u"");
      return;
    }
    summaries_.push_back({begin, end, std::move(done)});
    ProcessPendingSummaries();
  }

  void OnPersonalDataChanged() override {
    if (clearing_) {
      MaybeFinishDeletion();
    } else {
      ProcessNextDeletion();
      ProcessPendingSummaries();
    }
  }

 private:
  struct Deletion {
    base::Time begin;
    base::Time end;
    base::OnceCallback<void(bool)> done;
  };

  struct Summary {
    base::Time begin;
    base::Time end;
    base::OnceCallback<void(std::u16string)> done;
  };

  void ProcessPendingSummaries() {
    if (storage_failed_ || clearing_ || !personal_data_->IsDataLoaded() ||
        HasPendingDataChanges()) {
      return;
    }
    auto pending = std::exchange(summaries_, {});
    for (auto& summary : pending) {
      auto counts = browsing_data::CountAutofillProfileData(
          *personal_data_, summary.begin, summary.end);
      webdata_->GetCountOfValuesContainedBetween(
          summary.begin, summary.end,
          base::BindOnce(&LocalPersonalDataService::OnSuggestionCount,
                         base::Unretained(this), summary.begin, summary.end,
                         counts, std::move(summary.done)));
    }
  }

  void OnSuggestionCount(
      base::Time begin,
      base::Time end,
      browsing_data::AutofillProfileCounts counts,
      base::OnceCallback<void(std::u16string)> done,
      WebDataServiceBase::Handle,
      std::unique_ptr<WDTypedResult> result) {
    if (!result || result->GetType() != INT64_RESULT) {
      std::move(done).Run(u"");
      return;
    }
    const int64_t suggestions =
        static_cast<const WDResult<int64_t>&>(*result).GetValue();
    webdata_->GetEntityInstances(base::BindOnce(
        [](base::Time begin, base::Time end,
           browsing_data::AutofillProfileCounts counts, int64_t suggestions,
           base::OnceCallback<void(std::u16string)> done,
           WebDataServiceBase::Handle,
           std::unique_ptr<WDTypedResult> result) {
          if (!result || result->GetType() != AUTOFILL_ENTITY_INSTANCE_RESULT) {
            std::move(done).Run(u"");
            return;
          }
          const auto& stored_entities =
              static_cast<const WDResult<std::vector<autofill::EntityInstance>>&>(
                  *result)
                  .GetValue();
          const int64_t entities = std::ranges::count_if(
              stored_entities, [begin, end](const auto& entity) {
                return entity.date_modified() >= begin &&
                       entity.date_modified() < end;
              });
          std::move(done).Run(browsing_data::FormatAutofillCounterText(
              counts.credit_cards, counts.addresses, suggestions, entities, 0));
        },
        begin, end, counts, suggestions, std::move(done)));
  }

  bool HasPendingDataChanges() const {
    return personal_data_->address_data_manager()
               .IsAwaitingPendingAddressChanges() ||
           personal_data_->payments_data_manager().HasPendingPaymentQueries();
  }

  void ProcessNextDeletion() {
    if (deletions_.empty() || clearing_ || storage_failed_ ||
        !personal_data_->IsDataLoaded() || HasPendingDataChanges()) {
      return;
    }
    clearing_ = true;
    const base::Time begin = deletions_.front().begin;
    const base::Time end = deletions_.front().end;
    webdata_->RemoveFormElementsAddedBetween(begin, end);
    if (entity_data_) {
      entity_data_->RemoveEntityInstancesModifiedBetween(begin, end);
    } else {
      webdata_->RemoveEntityInstancesModifiedBetween(begin, end);
    }
    strike_database_->ClearAllStrikes();
    autofill::prefs::ClearEmailVerificationState(&prefs_.get(), begin, end);
    personal_data_->address_data_manager().RemoveLocalProfilesModifiedBetween(
        begin, end);
    personal_data_->payments_data_manager().RemoveLocalDataModifiedBetween(
        begin, end);
    deletion_dispatched_ = true;
    MaybeFinishDeletion();
  }

  void MaybeFinishDeletion() {
    if (!clearing_ || !deletion_dispatched_ || barrier_posted_ ||
        HasPendingDataChanges()) {
      return;
    }
    barrier_posted_ = true;
    if (!webdata_->GetDBTaskRunner()->PostTaskAndReply(
            FROM_HERE, base::DoNothing(),
            base::BindOnce(&LocalPersonalDataService::FinishDeletion,
                           base::Unretained(this), true))) {
      FinishDeletion(false);
    }
  }

  void FinishDeletion(bool success) {
    if (!clearing_) {
      return;
    }
    auto done = std::move(deletions_.front().done);
    deletions_.pop_front();
    clearing_ = false;
    deletion_dispatched_ = false;
    barrier_posted_ = false;
    std::move(done).Run(success);
    ProcessNextDeletion();
    ProcessPendingSummaries();
  }

  void OnStorageFailure(sql::InitStatus status, const std::string&) {
    LOG(ERROR) << "Personal data storage initialization failed: "
               << static_cast<int>(status);
    if (status == sql::INIT_OK_WITH_DATA_LOSS) {
      return;
    }
    storage_failed_ = true;
    clearing_ = false;
    deletion_dispatched_ = false;
    barrier_posted_ = false;
    auto pending = std::exchange(deletions_, {});
    for (auto& deletion : pending) {
      std::move(deletion.done).Run(false);
    }
    auto pending_summaries = std::exchange(summaries_, {});
    for (auto& summary : pending_summaries) {
      std::move(summary.done).Run(u"");
    }
  }

  void OnEncryptor(scoped_refptr<os_crypt_async::Encryptor> encryptor) {
    if (!encryptor || !encryptor->IsEncryptionAvailable()) {
      database_->AbortPendingLoad("Personal data encryption key unavailable");
      return;
    }
    database_->LoadDatabaseWithEncryptor(std::move(encryptor));
  }

  const base::FilePath directory_;
  const raw_ref<PrefService> prefs_;
  std::unique_ptr<os_crypt_async::OSCryptAsync> crypt_;
  scoped_refptr<WebDatabaseService> database_;
  scoped_refptr<autofill::AutofillWebDataService> webdata_;
  std::unique_ptr<strike_database::StrikeDatabase> strike_database_;
  autofill::AutofillImageFetcherImpl image_fetcher_;
  std::unique_ptr<autofill::PersonalDataManager> personal_data_;
  std::unique_ptr<autofill::EntityDataManager> entity_data_;
  base::ScopedObservation<autofill::PersonalDataManager,
                          autofill::PersonalDataManagerObserver>
      observation_{this};
  std::deque<Deletion> deletions_;
  std::deque<Summary> summaries_;
  bool storage_failed_ = false;
  bool clearing_ = false;
  bool deletion_dispatched_ = false;
  bool barrier_posted_ = false;
};

class LocalPersonalDataServices {
 public:
  LocalPersonalDataService& Get(
      const base::FilePath& directory,
      const base::android::JavaRef<jobject>& java_image_fetcher) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    CHECK(directory.IsAbsolute() && !directory.ReferencesParent());
    auto [entry, inserted] = services_.try_emplace(directory);
    if (inserted) {
      entry->second = std::make_unique<LocalPersonalDataService>(
          directory, java_image_fetcher);
    }
    return *entry->second;
  }

 private:
  std::map<base::FilePath, std::unique_ptr<LocalPersonalDataService>> services_;
  SEQUENCE_CHECKER(sequence_checker_);
};

LocalPersonalDataServices& GetServices() {
  static base::NoDestructor<LocalPersonalDataServices> services;
  return *services;
}

}

autofill::PersonalDataManager& GetLocalPersonalDataManager(
    const base::FilePath& directory,
    const base::android::JavaRef<jobject>& java_image_fetcher) {
  return GetServices().Get(directory, java_image_fetcher).manager(java_image_fetcher);
}

autofill::EntityDataManager& GetLocalEntityDataManager(
    const base::FilePath& directory,
    const base::android::JavaRef<jobject>& java_image_fetcher) {
  auto& service = GetServices().Get(directory, java_image_fetcher);
  service.manager(java_image_fetcher);
  return service.entity_manager();
}

void GetLocalPersonalDataSummary(
    const base::FilePath& directory,
    const base::android::JavaRef<jobject>& java_image_fetcher,
    base::Time begin,
    base::Time end,
    base::OnceCallback<void(std::u16string)> done) {
  auto& service = GetServices().Get(directory, java_image_fetcher);
  service.manager(java_image_fetcher);
  service.GetSummary(begin, end, std::move(done));
}

void ClearLocalPersonalData(
    const base::FilePath& directory,
    const base::android::JavaRef<jobject>& java_image_fetcher,
    base::Time begin,
    base::Time end,
    base::OnceCallback<void(bool)> done) {
  auto& service = GetServices().Get(directory, java_image_fetcher);
  service.manager(java_image_fetcher);
  service.ClearData(begin, end, std::move(done));
}

}

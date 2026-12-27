#include "components/search_engines/profile_search_service.h"

#include <string>
#include <utility>

#include "base/check.h"
#include "base/check_op.h"
#include "base/files/file_path.h"
#include "base/files/file_util.h"
#include "base/functional/bind.h"
#include "base/functional/callback.h"
#include "base/logging.h"
#include "base/memory/scoped_refptr.h"
#include "base/task/sequenced_task_runner.h"
#include "base/task/thread_pool.h"
#include "components/os_crypt/async/common/encryptor.h"
#include "components/pref_registry/pref_registry_syncable.h"
#include "components/prefs/pref_service.h"
#include "components/prefs/pref_service_factory.h"
#include "components/prefs/pref_store.h"
#include "components/regional_capabilities/regional_capabilities_prefs.h"
#include "components/search_engines/default_search_manager.h"
#include "components/search_engines/enterprise/enterprise_search_manager.h"
#include "components/search_engines/keyword_table.h"
#include "components/search_engines/keyword_web_data_service.h"
#include "components/search_engines/search_terms_data.h"
#include "components/search_engines/template_url_prepopulate_data_resolver.h"
#include "components/search_engines/template_url_service.h"
#include "components/search_engines/template_url_service_client.h"
#include "components/webdata/common/web_database_service.h"

namespace search_engines {

ProfileSearchService::Clients::Clients() = default;
ProfileSearchService::Clients::Clients(Clients&&) = default;
ProfileSearchService::Clients::~Clients() = default;

std::unique_ptr<PrefService> ProfileSearchService::CreatePreferences(
    const base::FilePath& profile_directory,
    scoped_refptr<PrefStore> managed_preferences,
    PreferenceReadMode mode) {
  CHECK(profile_directory.IsAbsolute());

  auto registry = base::MakeRefCounted<user_prefs::PrefRegistrySyncable>();
  DefaultSearchManager::RegisterProfilePrefs(registry.get());
  EnterpriseSearchManager::RegisterProfilePrefs(registry.get());
  TemplateURLService::RegisterProfilePrefs(registry.get());
  SearchEngineChoiceService::RegisterProfilePrefs(registry.get());
  regional_capabilities::prefs::RegisterProfilePrefs(registry.get());

  const base::FilePath preferences_path =
      profile_directory.AppendASCII("Search Preferences");
  auto file_runner = base::ThreadPool::CreateSequencedTaskRunnerForResource(
      {base::MayBlock(), base::TaskPriority::USER_VISIBLE,
       base::TaskShutdownBehavior::BLOCK_SHUTDOWN},
      preferences_path);
  auto create_directory = base::BindOnce(
      [](const base::FilePath& directory) {
        if (!base::CreateDirectory(directory)) {
          LOG(ERROR) << "Unable to create search profile directory";
        }
      },
      profile_directory);
  if (mode == PreferenceReadMode::kAsync) {
    file_runner->PostTask(FROM_HERE, std::move(create_directory));
  } else {
    std::move(create_directory).Run();
  }

  PrefServiceFactory factory;
  factory.set_managed_prefs(std::move(managed_preferences));
  factory.SetUserPrefsFile(preferences_path, file_runner.get());
  factory.set_async(mode == PreferenceReadMode::kAsync);
  return factory.Create(registry);
}

ProfileSearchService::ProfileSearchService(
    const base::FilePath& profile_directory,
    std::unique_ptr<PrefService> preferences,
    scoped_refptr<os_crypt_async::Encryptor> encryptor,
    PrefService& local_state,
    signin::IdentityManager* identity_manager,
    policy::ManagementService& management_service,
    metrics::ProfileMetricsService& metrics_service,
    Clients clients)
    : preferences_(std::move(preferences)) {
  CHECK(profile_directory.IsAbsolute());
  CHECK(preferences_);
  CHECK(encryptor);
  CHECK_NE(preferences_->GetInitializationStatus(),
           PrefService::INITIALIZATION_STATUS_WAITING);
  CHECK(clients.regional);
  CHECK(clients.choice);
  CHECK(clients.search_terms);

  regional_capabilities_ =
      std::make_unique<regional_capabilities::RegionalCapabilitiesService>(
          *preferences_, std::move(clients.regional));
  prepopulate_resolver_ =
      std::make_unique<TemplateURLPrepopulateData::Resolver>(
          *preferences_, *regional_capabilities_);
  search_engine_choice_ = std::make_unique<SearchEngineChoiceService>(
      std::move(clients.choice), *preferences_, &local_state,
      *regional_capabilities_, *prepopulate_resolver_, identity_manager,
      management_service, metrics_service);
  search_engine_choice_->Init();

  const base::FilePath database_path =
      profile_directory.AppendASCII("Search Web Data");
  auto ui_runner = base::SequencedTaskRunner::GetCurrentDefault();
  auto database_runner = base::ThreadPool::CreateSequencedTaskRunnerForResource(
      {base::MayBlock(), base::TaskPriority::USER_VISIBLE,
       base::TaskShutdownBehavior::BLOCK_SHUTDOWN},
      database_path);
  database_ = base::MakeRefCounted<WebDatabaseService>(database_path, ui_runner,
                                                       database_runner);
  database_->AddTable(std::make_unique<KeywordTable>());
  database_->LoadDatabaseWithEncryptor(std::move(encryptor));
  keyword_data_ =
      base::MakeRefCounted<KeywordWebDataService>(database_, ui_runner);
  keyword_data_->Init(base::BindOnce([](sql::InitStatus, const std::string&) {
    LOG(ERROR) << "Unable to open the search engine database";
  }));

  template_url_service_ = std::make_unique<TemplateURLService>(
      *preferences_, *search_engine_choice_, *prepopulate_resolver_,
      *regional_capabilities_, metrics_service, std::move(clients.search_terms),
      keyword_data_, std::move(clients.history), base::RepeatingClosure());
}

ProfileSearchService::~ProfileSearchService() {
  DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
  template_url_service_->Shutdown();
  keyword_data_->ShutdownOnUISequence();
  database_->ShutdownDatabase();
  preferences_->CommitPendingWrite();
}

TemplateURLService& ProfileSearchService::template_url_service() {
  DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
  return *template_url_service_;
}

SearchEngineChoiceService&
ProfileSearchService::search_engine_choice_service() {
  DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
  return *search_engine_choice_;
}

regional_capabilities::RegionalCapabilitiesService&
ProfileSearchService::regional_capabilities_service() {
  DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
  return *regional_capabilities_;
}

}

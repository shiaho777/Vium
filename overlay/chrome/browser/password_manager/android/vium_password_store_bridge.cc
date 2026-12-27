#include "chrome/browser/password_manager/android/vium_password_store_bridge.h"

#include <stdint.h>

#include <algorithm>
#include <functional>
#include <limits>
#include <map>
#include <memory>
#include <optional>
#include <string>
#include <tuple>
#include <utility>
#include <vector>

#include "base/android/callback_android.h"
#include "base/android/jni_android.h"
#include "base/android/jni_string.h"
#include "base/android/scoped_java_ref.h"
#include "base/callback_list.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/functional/callback_helpers.h"
#include "base/memory/raw_ref.h"
#include "base/memory/weak_ptr.h"
#include "base/no_destructor.h"
#include "base/task/sequenced_task_runner.h"
#include "base/task/thread_pool.h"
#include "base/threading/sequence_bound.h"
#include "chrome/browser/autofill/android/vium_personal_data_crypto.h"
#include "chrome/browser/profiles/android/vium_profile_preferences_bridge.h"
#include "chrome/grit/generated_resources.h"
#include "components/browsing_data/core/password_counter_data.h"
#include "components/browsing_data/core/password_counter_text.h"
#include "components/os_crypt/async/browser/os_crypt_async.h"
#include "components/os_crypt/async/common/encryptor.h"
#include "components/password_manager/core/browser/form_parsing/signon_realm.h"
#include "components/password_manager/core/browser/password_form_digest.h"
#include "components/password_manager/core/browser/password_store/login_database.h"
#include "components/password_manager/core/browser/password_store/password_form_converters.h"
#include "components/password_manager/core/browser/ui/password_reuse_check.h"
#include "components/password_manager/core/browser/ui/weak_check_utility.h"
#include "sql/transaction.h"
#include "third_party/abseil-cpp/absl/container/flat_hash_set.h"
#include "ui/base/l10n/l10n_util.h"
#include "url/android/gurl_android.h"

namespace {

using password_manager::LoginDatabase;
using password_manager::PasswordString;
using password_manager::StoredCredential;

struct Snapshot {
  bool success = false;
  std::vector<StoredCredential> credentials;
};

bool SameCredential(const StoredCredential& lhs, const StoredCredential& rhs) {
  return lhs.signon_realm == rhs.signon_realm &&
         lhs.username_value == rhs.username_value &&
         lhs.password_value == rhs.password_value &&
         lhs.blocked_by_user == rhs.blocked_by_user &&
         lhs.federation_origin == rhs.federation_origin;
}

bool IsPassword(const StoredCredential& credential) {
  return !credential.blocked_by_user && !credential.federation_origin.IsValid();
}

bool IsSecureWebUrl(const GURL& url) {
  return url.is_valid() && url.SchemeIs("https") && !url.has_username() &&
         !url.has_password();
}

std::vector<StoredCredential> GroupCredentials(
    std::vector<StoredCredential> credentials) {
  using Key = std::tuple<std::string, std::u16string, bool, std::string>;
  std::map<Key, std::vector<size_t>> groups;
  std::vector<StoredCredential> grouped;
  for (auto& credential : credentials) {
    auto& bucket = groups[{credential.signon_realm, credential.username_value,
                           credential.blocked_by_user,
                           credential.federation_origin.Serialize()}];
    if (std::ranges::any_of(bucket, [&](size_t index) {
          return credential.password_value == grouped[index].password_value;
        })) {
      continue;
    }
    bucket.push_back(grouped.size());
    grouped.push_back(std::move(credential));
  }
  return grouped;
}

struct HealthCounts {
  int compromised = -1;
  int weak = -1;
  int reused = -1;
};

class PasswordDatabase {
 public:
  explicit PasswordDatabase(base::FilePath directory)
      : directory_(std::move(directory)) {}

  Snapshot Open(scoped_refptr<os_crypt_async::Encryptor> encryptor) {
    if (!encryptor || !encryptor->IsEncryptionAvailable()) {
      return {};
    }
    auto database = std::make_unique<LoginDatabase>(
        directory_.AppendASCII("Login Data"),
        password_manager::IsAccountStore(false),
        LoginDatabase::DeletingUndecryptablePasswordsEnabled(false));
    if (!database->Init(base::DoNothing(), std::move(encryptor))) {
      return {};
    }
    database_ = std::move(database);
    return Read();
  }

  Snapshot Add(StoredCredential credential) {
    if (!database_ || database_->AddLogin(std::move(credential)).empty()) {
      return {};
    }
    return Read();
  }

  Snapshot ListEntries() {
    return database_ ? Read() : Snapshot{};
  }

  std::optional<StoredCredential> ReadEntry(int32_t id, const GURL& url,
                                             const std::u16string& username) {
    auto snapshot = ReadRaw();
    if (!snapshot.success) return std::nullopt;
    for (auto& credential : snapshot.credentials) {
      if (credential.primary_key && credential.primary_key->value() == id &&
          credential.url == url && credential.username_value == username && IsPassword(credential)) {
        return std::move(credential);
      }
    }
    return std::nullopt;
  }

  Snapshot EditEntry(int32_t id, const GURL& url, const std::u16string& old_username,
                     const PasswordString& old_password, const std::u16string& username,
                     const PasswordString& password) {
    if (!database_ || password.empty()) return {};
    auto transaction = database_->CreateTransaction();
    if (!transaction->Begin()) return {};
    auto snapshot = ReadRaw();
    if (!snapshot.success) return {};
    auto found = std::ranges::find_if(snapshot.credentials, [&](const auto& credential) {
      return credential.primary_key && credential.primary_key->value() == id &&
             credential.url == url && credential.username_value == old_username &&
             credential.password_value == old_password && IsPassword(credential);
    });
    if (found == snapshot.credentials.end()) return {};
    if (username == old_username && password == old_password) {
      if (!transaction->Commit()) return {};
      return Read();
    }
    StoredCredential original = password_manager::CloneStoredCredential(*found);
    if (username != old_username && std::ranges::any_of(snapshot.credentials, [&](const auto& credential) {
          return IsPassword(credential) && credential.signon_realm == original.signon_realm &&
                 credential.username_value == username;
        })) {
      return {};
    }
    for (auto& credential : snapshot.credentials) {
      if (!SameCredential(credential, original)) continue;
      if (username != old_username) {
        if (!database_->RemoveLogin(credential, nullptr)) return {};
        credential.primary_key.reset();
        credential.username_value = username;
      }
      if (password != old_password) {
        credential.password_value = password;
        credential.date_password_modified = base::Time::Now();
        credential.password_issues.clear();
      }
      if (username == old_username) {
        if (database_->UpdateLogin(credential).empty()) return {};
      } else if (database_->AddLogin(std::move(credential)).empty()) {
        return {};
      }
    }
    if (!transaction->Commit()) return {};
    return Read();
  }

  Snapshot DeleteEntry(int32_t id, const GURL& url, const std::u16string& username, bool blocked) {
    if (!database_) return {};
    auto transaction = database_->CreateTransaction();
    if (!transaction->Begin()) return {};
    auto snapshot = ReadRaw();
    if (!snapshot.success) return {};
    auto found = std::ranges::find_if(snapshot.credentials, [&](const auto& credential) {
      return credential.primary_key && credential.primary_key->value() == id &&
             credential.url == url && credential.username_value == username &&
             credential.blocked_by_user == blocked && (blocked || IsPassword(credential));
    });
    if (found == snapshot.credentials.end()) return {};
    for (const auto& credential : snapshot.credentials) {
      if (SameCredential(credential, *found) && !database_->RemoveLogin(credential, nullptr)) return {};
    }
    if (!transaction->Commit()) return {};
    return Read();
  }

  Snapshot QuerySite(const GURL& url) {
    auto snapshot = ReadSite(url);
    if (snapshot.success) {
      std::ranges::sort(snapshot.credentials, std::greater<>(), &StoredCredential::date_last_used);
      snapshot.credentials = GroupCredentials(std::move(snapshot.credentials));
    }
    return snapshot;
  }

  Snapshot SaveSite(StoredCredential submitted,
                    bool update,
                    PasswordString expected_password) {
    if (!database_ || !IsSecureWebUrl(submitted.url) ||
        !IsSecureWebUrl(submitted.action) || submitted.password_value.empty() ||
        password_manager::GetSignonRealm(submitted.action) != submitted.signon_realm) {
      return {};
    }
    auto transaction = database_->CreateTransaction();
    if (!transaction->Begin()) return {};
    auto snapshot = ReadSite(submitted.url);
    if (!snapshot.success || std::ranges::any_of(snapshot.credentials,
        [](const auto& credential) { return credential.blocked_by_user; })) {
      return {};
    }
    bool found = false;
    for (auto& credential : snapshot.credentials) {
      if (!IsPassword(credential) || credential.username_value != submitted.username_value) {
        continue;
      }
      if (update && credential.password_value != expected_password) continue;
      if (!update && credential.password_value != submitted.password_value) return {};
      found = true;
      if (credential.password_value != submitted.password_value) {
        credential.password_value = submitted.password_value;
        credential.date_password_modified = submitted.date_password_modified;
        credential.password_issues.clear();
      }
      credential.date_last_used = submitted.date_last_used;
      if (credential.times_used_in_html_form < std::numeric_limits<int>::max()) {
        ++credential.times_used_in_html_form;
      }
      if (database_->UpdateLogin(credential).empty()) return {};
    }
    if (!found) {
      if (update || database_->AddLogin(std::move(submitted)).empty()) return {};
    }
    if (!transaction->Commit()) return {};
    return Read();
  }

  Snapshot BlockSite(const GURL& url) {
    auto snapshot = ReadSite(url);
    if (!snapshot.success) return {};
    if (std::ranges::any_of(snapshot.credentials,
          [](const auto& credential) { return credential.blocked_by_user; })) {
      return Read();
    }
    StoredCredential credential;
    credential.url = GURL(password_manager::GetSignonRealm(url));
    credential.signon_realm = password_manager::GetSignonRealm(url);
    credential.blocked_by_user = true;
    credential.date_created = base::Time::Now();
    return Add(std::move(credential));
  }

  Snapshot Edit(StoredCredential original, PasswordString password) {
    if (!database_) {
      return {};
    }
    std::vector<StoredCredential> credentials;
    if (database_->GetAllLogins(&credentials) !=
        password_manager::FormRetrievalResult::kSuccess) {
      return {};
    }
    auto transaction = database_->CreateTransaction();
    if (!transaction->Begin()) {
      return {};
    }
    bool changed = false;
    for (auto& credential : credentials) {
      if (!SameCredential(credential, original)) {
        continue;
      }
      credential.password_value = password;
      credential.date_password_modified = base::Time::Now();
      credential.password_issues.clear();
      if (database_->UpdateLogin(credential).empty()) {
        return {};
      }
      changed = true;
    }
    if (!changed || !transaction->Commit()) {
      return {};
    }
    return Read();
  }

  Snapshot Clear(base::Time begin, base::Time end) {
    if (!database_) {
      return {};
    }
    if (begin >= end) {
      return Read();
    }
    base::Time last = end.is_max() ? end : end - base::Microseconds(1);
    if (!database_->RemoveLoginsCreatedBetween(begin, last, nullptr)) {
      return {};
    }
    return Read();
  }

  HealthCounts CheckHealth() {
    if (!database_) return {};
    auto snapshot = Read();
    if (!snapshot.success) return {};

    std::vector<password_manager::PasswordReuseCredential> entries;
    absl::flat_hash_set<PasswordString> passwords;
    int known_compromised = 0;
    for (const auto& credential : snapshot.credentials) {
      if (!IsPassword(credential)) continue;
      if (credential.password_issues.contains(password_manager::InsecureType::kLeaked) ||
          credential.password_issues.contains(password_manager::InsecureType::kPhished)) {
        ++known_compromised;
      }
      if (credential.password_value.empty()) continue;
      entries.push_back({credential.username_value, credential.password_value,
                         {credential.signon_realm}});
      passwords.insert(credential.password_value);
    }
    const auto weak = password_manager::BulkWeakCheck(std::move(passwords));
    const auto reused = password_manager::CheckPasswordReuse(entries, {});
    HealthCounts counts{known_compromised > 0 ? known_compromised : -1, 0, 0};
    for (const auto& entry : entries) {
      if (weak.contains(entry.password)) ++counts.weak;
      if (reused.contains(entry.password)) ++counts.reused;
    }
    return counts;
  }

  std::optional<browsing_data::PasswordCounterData> Summary(base::Time begin,
                                                            base::Time end) {
    if (!database_) {
      return std::nullopt;
    }
    std::vector<StoredCredential> credentials;
    if (!database_->GetAutofillableLogins(&credentials)) {
      return std::nullopt;
    }
    return browsing_data::CountPasswordData(std::move(credentials), begin, end);
  }

 private:
  Snapshot ReadSite(const GURL& url) {
    if (!database_ || !IsSecureWebUrl(url)) return {};
    std::string realm = password_manager::GetSignonRealm(url);
    std::vector<StoredCredential> credentials;
    if (!database_->GetLogins(password_manager::PasswordFormDigest(
            password_manager::PasswordForm::Scheme::kHtml, realm, url), false, &credentials)) {
      return {};
    }
    std::erase_if(credentials, [&](const auto& credential) {
      return credential.signon_realm != realm ||
             credential.scheme != password_manager::PasswordForm::Scheme::kHtml;
    });
    return {true, std::move(credentials)};
  }

  Snapshot ReadRaw() {
    std::vector<StoredCredential> credentials;
    if (!database_ || database_->GetAllLogins(&credentials) !=
        password_manager::FormRetrievalResult::kSuccess) {
      return {};
    }
    return {true, std::move(credentials)};
  }

  Snapshot Read() {
    auto snapshot = ReadRaw();
    if (snapshot.success) snapshot.credentials = GroupCredentials(std::move(snapshot.credentials));
    return snapshot;
  }

  const base::FilePath directory_;
  std::unique_ptr<LoginDatabase> database_;
};

class LocalPasswordStore {
 public:
  explicit LocalPasswordStore(const base::FilePath& directory)
      : database_(base::ThreadPool::CreateSequencedTaskRunnerForResource(
                      {base::MayBlock(), base::TaskPriority::USER_VISIBLE,
                       base::TaskShutdownBehavior::BLOCK_SHUTDOWN},
                      directory.AppendASCII("Login Data")),
                  directory),
        crypt_(vium::CreateLocalPasswordDataCrypt(directory)) {
    crypt_->GetInstance(base::BindOnce(&LocalPasswordStore::OnEncryptor,
                                       base::Unretained(this)));
  }

  bool ready() const { return ready_; }
  const std::vector<StoredCredential>& credentials() const {
    return credentials_;
  }

  base::CallbackListSubscription Observe(base::RepeatingClosure callback) {
    return observers_.Add(std::move(callback));
  }

  void Add(StoredCredential credential) {
    RunAfterOpen(base::BindOnce(&LocalPasswordStore::AddNow,
                                base::Unretained(this), std::move(credential)));
  }

  void ListEntries(base::OnceCallback<void(Snapshot)> complete) {
    RunAfterOpen(base::BindOnce(&LocalPasswordStore::ListEntriesNow,
        base::Unretained(this), std::move(complete)));
  }

  void ReadEntry(int32_t id, GURL url, std::u16string username,
                 base::OnceCallback<void(std::optional<StoredCredential>)> complete) {
    RunAfterOpen(base::BindOnce(&LocalPasswordStore::ReadEntryNow,
        base::Unretained(this), id, std::move(url), std::move(username), std::move(complete)));
  }

  void EditEntry(int32_t id, GURL url, std::u16string old_username, PasswordString old_password,
                 std::u16string username, PasswordString password, base::OnceCallback<void(bool)> complete) {
    RunAfterOpen(base::BindOnce(&LocalPasswordStore::EditEntryNow, base::Unretained(this),
        id, std::move(url), std::move(old_username), std::move(old_password),
        std::move(username), std::move(password), std::move(complete)));
  }

  void DeleteEntry(int32_t id, GURL url, std::u16string username, bool blocked,
                   base::OnceCallback<void(bool)> complete) {
    RunAfterOpen(base::BindOnce(&LocalPasswordStore::DeleteEntryNow, base::Unretained(this),
        id, std::move(url), std::move(username), blocked, std::move(complete)));
  }

  void QuerySite(GURL url, base::OnceCallback<void(Snapshot)> complete) {
    RunAfterOpen(base::BindOnce(&LocalPasswordStore::QuerySiteNow,
        base::Unretained(this), std::move(url), std::move(complete)));
  }

  void SaveSite(StoredCredential submitted, bool update, PasswordString expected_password,
                base::OnceCallback<void(bool)> complete) {
    RunAfterOpen(base::BindOnce(&LocalPasswordStore::SaveSiteNow, base::Unretained(this),
        std::move(submitted), update, std::move(expected_password), std::move(complete)));
  }

  void BlockSite(GURL url, base::OnceCallback<void(bool)> complete) {
    RunAfterOpen(base::BindOnce(&LocalPasswordStore::BlockSiteNow, base::Unretained(this),
        std::move(url), std::move(complete)));
  }

  bool Edit(StoredCredential original,
            PasswordString password,
            base::OnceCallback<void(bool)> complete) {
    if (!ready_ || password.empty() || password == original.password_value ||
        !std::ranges::any_of(credentials_, [&](const auto& credential) {
          return IsPassword(credential) && SameCredential(credential, original);
        })) {
      return false;
    }
    database_.AsyncCall(&PasswordDatabase::Edit)
        .WithArgs(std::move(original), std::move(password))
        .Then(base::BindOnce(&LocalPasswordStore::OnOperation,
                             base::Unretained(this), std::move(complete)));
    return true;
  }

  void Clear(base::Time begin,
             base::Time end,
             base::OnceCallback<void(bool)> complete) {
    RunAfterOpen(base::BindOnce(&LocalPasswordStore::ClearNow,
                                base::Unretained(this), begin, end,
                                std::move(complete)));
  }

  void CheckHealth(base::OnceCallback<void(HealthCounts)> complete) {
    RunAfterOpen(base::BindOnce(&LocalPasswordStore::CheckHealthNow,
                                base::Unretained(this), std::move(complete)));
  }

  void Summary(base::Time begin,
               base::Time end,
               base::OnceCallback<void(std::u16string)> complete) {
    RunAfterOpen(base::BindOnce(&LocalPasswordStore::SummaryNow,
                                base::Unretained(this), begin, end,
                                std::move(complete)));
  }

 private:
  void OnEncryptor(scoped_refptr<os_crypt_async::Encryptor> encryptor) {
    database_.AsyncCall(&PasswordDatabase::Open)
        .WithArgs(std::move(encryptor))
        .Then(base::BindOnce(&LocalPasswordStore::OnOpen,
                             base::Unretained(this)));
  }

  void OnOpen(Snapshot snapshot) {
    opened_ = true;
    OnOperation(base::DoNothing(), std::move(snapshot));
    auto pending = std::move(pending_);
    for (auto& task : pending) {
      std::move(task).Run();
    }
  }

  void RunAfterOpen(base::OnceClosure task) {
    if (opened_) {
      std::move(task).Run();
    } else {
      pending_.push_back(std::move(task));
    }
  }

  void ListEntriesNow(base::OnceCallback<void(Snapshot)> complete) {
    if (!ready_) {
      std::move(complete).Run({});
      return;
    }
    database_.AsyncCall(&PasswordDatabase::ListEntries).Then(std::move(complete));
  }

  void ReadEntryNow(int32_t id, GURL url, std::u16string username,
                    base::OnceCallback<void(std::optional<StoredCredential>)> complete) {
    if (!ready_) {
      std::move(complete).Run(std::nullopt);
      return;
    }
    database_.AsyncCall(&PasswordDatabase::ReadEntry)
        .WithArgs(id, std::move(url), std::move(username)).Then(std::move(complete));
  }

  void EditEntryNow(int32_t id, GURL url, std::u16string old_username, PasswordString old_password,
                    std::u16string username, PasswordString password, base::OnceCallback<void(bool)> complete) {
    if (!ready_) {
      std::move(complete).Run(false);
      return;
    }
    database_.AsyncCall(&PasswordDatabase::EditEntry)
        .WithArgs(id, std::move(url), std::move(old_username), std::move(old_password),
                  std::move(username), std::move(password))
        .Then(base::BindOnce(&LocalPasswordStore::OnOperation, base::Unretained(this), std::move(complete)));
  }

  void DeleteEntryNow(int32_t id, GURL url, std::u16string username, bool blocked,
                      base::OnceCallback<void(bool)> complete) {
    if (!ready_) {
      std::move(complete).Run(false);
      return;
    }
    database_.AsyncCall(&PasswordDatabase::DeleteEntry)
        .WithArgs(id, std::move(url), std::move(username), blocked)
        .Then(base::BindOnce(&LocalPasswordStore::OnOperation, base::Unretained(this), std::move(complete)));
  }

  void QuerySiteNow(GURL url, base::OnceCallback<void(Snapshot)> complete) {
    if (!ready_) {
      std::move(complete).Run({});
      return;
    }
    database_.AsyncCall(&PasswordDatabase::QuerySite)
        .WithArgs(std::move(url)).Then(std::move(complete));
  }

  void SaveSiteNow(StoredCredential submitted, bool update, PasswordString expected_password,
                   base::OnceCallback<void(bool)> complete) {
    if (!ready_) {
      std::move(complete).Run(false);
      return;
    }
    database_.AsyncCall(&PasswordDatabase::SaveSite)
        .WithArgs(std::move(submitted), update, std::move(expected_password))
        .Then(base::BindOnce(&LocalPasswordStore::OnOperation,
                             base::Unretained(this), std::move(complete)));
  }

  void BlockSiteNow(GURL url, base::OnceCallback<void(bool)> complete) {
    if (!ready_) {
      std::move(complete).Run(false);
      return;
    }
    database_.AsyncCall(&PasswordDatabase::BlockSite)
        .WithArgs(std::move(url))
        .Then(base::BindOnce(&LocalPasswordStore::OnOperation,
                             base::Unretained(this), std::move(complete)));
  }

  void AddNow(StoredCredential credential) {
    if (!ready_) {
      return;
    }
    database_.AsyncCall(&PasswordDatabase::Add)
        .WithArgs(std::move(credential))
        .Then(base::BindOnce(&LocalPasswordStore::OnOperation,
                             base::Unretained(this), base::DoNothing()));
  }

  void ClearNow(base::Time begin,
                base::Time end,
                base::OnceCallback<void(bool)> complete) {
    if (!ready_) {
      std::move(complete).Run(false);
      return;
    }
    database_.AsyncCall(&PasswordDatabase::Clear)
        .WithArgs(begin, end)
        .Then(base::BindOnce(&LocalPasswordStore::OnOperation,
                             base::Unretained(this), std::move(complete)));
  }

  void CheckHealthNow(base::OnceCallback<void(HealthCounts)> complete) {
    if (!ready_) {
      std::move(complete).Run({});
      return;
    }
    database_.AsyncCall(&PasswordDatabase::CheckHealth).Then(std::move(complete));
  }

  void SummaryNow(base::Time begin,
                  base::Time end,
                  base::OnceCallback<void(std::u16string)> complete) {
    if (!ready_) {
      std::move(complete).Run(std::u16string());
      return;
    }
    database_.AsyncCall(&PasswordDatabase::Summary)
        .WithArgs(begin, end)
        .Then(base::BindOnce(
            [](base::OnceCallback<void(std::u16string)> complete,
               std::optional<browsing_data::PasswordCounterData> data) {
              std::move(complete).Run(
                  data ? browsing_data::FormatPasswordCounterText(
                             data->count, data->domain_examples, false, 0, {})
                       : std::u16string());
            },
            std::move(complete)));
  }

  void OnOperation(base::OnceCallback<void(bool)> complete, Snapshot snapshot) {
    if (snapshot.success) {
      ready_ = true;
      credentials_ = std::move(snapshot.credentials);
      observers_.Notify();
    }
    std::move(complete).Run(snapshot.success);
  }

  base::SequenceBound<PasswordDatabase> database_;
  std::unique_ptr<os_crypt_async::OSCryptAsync> crypt_;
  bool opened_ = false;
  bool ready_ = false;
  std::vector<base::OnceClosure> pending_;
  std::vector<StoredCredential> credentials_;
  base::RepeatingClosureList observers_;
};

LocalPasswordStore& GetLocalPasswordStore(const base::FilePath& directory) {
  static base::NoDestructor<
      std::map<base::FilePath, std::unique_ptr<LocalPasswordStore>>>
      stores;
  auto& store = (*stores)[directory];
  if (!store) {
    store = std::make_unique<LocalPasswordStore>(directory);
  }
  return *store;
}

}  // namespace

class PasswordStoreBridge {
 public:
  PasswordStoreBridge(const jni_zero::JavaRef<jobject>& java_bridge,
                      const base::FilePath& directory);
  void InsertPasswordCredentialInProfileStoreForTesting(
      JNIEnv* env,
      const jni_zero::JavaRef<jobject>& credential);
  void InsertPasswordCredentialInAccountStoreForTesting(
      JNIEnv* env,
      const jni_zero::JavaRef<jobject>& credential);
  void BlocklistForTesting(const std::string& url);
  bool EditPassword(JNIEnv* env,
                    const jni_zero::JavaRef<jobject>& credential,
                    const std::u16string& new_password);
  int32_t GetPasswordStoreCredentialsCountForAllStores(JNIEnv* env) const;
  int32_t GetPasswordStoreCredentialsCountForAccountStore(JNIEnv* env) const;
  int32_t GetPasswordStoreCredentialsCountForProfileStore(JNIEnv* env) const;
  void GetAllCredentials(
      JNIEnv* env,
      const jni_zero::JavaRef<jobjectArray>& java_credentials) const;
  void ClearAllPasswords(JNIEnv* env);
  void Destroy(JNIEnv* env);

 private:
  void Notify();
  void OnEdit(const GURL& url,
              const std::u16string& username,
              const PasswordString& password,
              bool success);

  jni_zero::ScopedJavaGlobalRef<jobject> java_bridge_;
  const raw_ref<LocalPasswordStore> store_;
  base::CallbackListSubscription subscription_;
  base::WeakPtrFactory<PasswordStoreBridge> weak_factory_{this};
};

#include "chrome/browser/password_manager/android/local_password_data_jni/ViumPasswordDataProvider_jni.h"
#include "chrome/browser/password_manager/android/password_store_jni/PasswordStoreBridge_jni.h"
#include "chrome/browser/password_manager/android/password_store_jni/PasswordStoreCredential_jni.h"

namespace {

StoredCredential JavaCredential(JNIEnv* env,
                                const jni_zero::JavaRef<jobject>& credential) {
  StoredCredential result;
  result.url = Java_PasswordStoreCredential_getUrl(env, credential);
  result.signon_realm = password_manager::GetSignonRealm(result.url);
  result.username_value =
      Java_PasswordStoreCredential_getUsername(env, credential);
  result.password_value =
      PasswordString(Java_PasswordStoreCredential_getPassword(env, credential));
  result.date_created = base::Time::Now();
  result.date_password_modified = result.date_created;
  return result;
}

}  // namespace

PasswordStoreBridge::PasswordStoreBridge(
    const jni_zero::JavaRef<jobject>& java_bridge,
    const base::FilePath& directory)
    : java_bridge_(java_bridge), store_(GetLocalPasswordStore(directory)) {
  subscription_ = store_->Observe(base::BindRepeating(
      &PasswordStoreBridge::Notify, weak_factory_.GetWeakPtr()));
  if (store_->ready()) {
    base::SequencedTaskRunner::GetCurrentDefault()->PostTask(
        FROM_HERE, base::BindOnce(&PasswordStoreBridge::Notify,
                                  weak_factory_.GetWeakPtr()));
  }
}

void PasswordStoreBridge::InsertPasswordCredentialInProfileStoreForTesting(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& credential) {
  auto form = JavaCredential(env, credential);
  if (form.url.is_valid() && !form.password_value.empty()) {
    store_->Add(std::move(form));
  }
}

void PasswordStoreBridge::InsertPasswordCredentialInAccountStoreForTesting(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& credential) {
  auto exception = jni_zero::ScopedJavaLocalRef<jclass>::Adopt(
      env, env->FindClass("java/lang/IllegalStateException"));
  env->ThrowNew(exception.obj(), "Account password storage is unavailable");
}

void PasswordStoreBridge::BlocklistForTesting(const std::string& url) {
  StoredCredential form;
  form.url = GURL(url);
  if (!form.url.is_valid()) {
    return;
  }
  form.signon_realm = password_manager::GetSignonRealm(form.url);
  form.blocked_by_user = true;
  form.date_created = base::Time::Now();
  store_->Add(std::move(form));
}

bool PasswordStoreBridge::EditPassword(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& credential,
    const std::u16string& new_password) {
  StoredCredential original = JavaCredential(env, credential);
  return store_->Edit(
      password_manager::CloneStoredCredential(original),
      PasswordString(std::u16string(new_password)),
      base::BindOnce(&PasswordStoreBridge::OnEdit, weak_factory_.GetWeakPtr(),
                     original.url, original.username_value,
                     PasswordString(std::u16string(new_password))));
}

int32_t PasswordStoreBridge::GetPasswordStoreCredentialsCountForAllStores(
    JNIEnv* env) const {
  return GetPasswordStoreCredentialsCountForProfileStore(env);
}

int32_t PasswordStoreBridge::GetPasswordStoreCredentialsCountForAccountStore(
    JNIEnv* env) const {
  return 0;
}

int32_t PasswordStoreBridge::GetPasswordStoreCredentialsCountForProfileStore(
    JNIEnv* env) const {
  return static_cast<int32_t>(
      std::ranges::count_if(store_->credentials(), IsPassword));
}

void PasswordStoreBridge::GetAllCredentials(
    JNIEnv* env,
    const jni_zero::JavaRef<jobjectArray>& java_credentials) const {
  int index = 0;
  for (const auto& credential : store_->credentials()) {
    if (IsPassword(credential)) {
      Java_PasswordStoreBridge_insertCredential(
          env, java_credentials, index++, credential.url,
          credential.username_value, credential.password_value.value());
    }
  }
}

void PasswordStoreBridge::ClearAllPasswords(JNIEnv* env) {
  store_->Clear(base::Time(), base::Time::Max(), base::DoNothing());
}

void PasswordStoreBridge::Destroy(JNIEnv* env) {
  delete this;
}

void PasswordStoreBridge::Notify() {
  Java_PasswordStoreBridge_passwordListAvailable(
      base::android::AttachCurrentThread(), java_bridge_,
      static_cast<int>(store_->credentials().size()));
}

void PasswordStoreBridge::OnEdit(const GURL& url,
                                 const std::u16string& username,
                                 const PasswordString& password,
                                 bool success) {
  if (!success) {
    return;
  }
  auto* env = base::android::AttachCurrentThread();
  Java_PasswordStoreBridge_onEditCredential(
      env, java_bridge_,
      Java_PasswordStoreBridge_createPasswordStoreCredential(env, url, username,
                                                             password.value()));
}

static int64_t JNI_PasswordStoreBridge_Init(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& java_bridge,
    const jni_zero::JavaRef<jobject>& profile) {
  return reinterpret_cast<intptr_t>(new PasswordStoreBridge(
      java_bridge,
      vium::GetLocalProfileDirectory(env, profile)));
}

namespace vium {
namespace {

base::Time PasswordDataTime(int64_t milliseconds) {
  if (milliseconds == std::numeric_limits<int64_t>::min()) {
    return base::Time::Min();
  }
  if (milliseconds == std::numeric_limits<int64_t>::max()) {
    return base::Time::Max();
  }
  return base::Time::FromMillisecondsSinceUnixEpoch(milliseconds);
}

}  // namespace

static void JNI_ViumPasswordDataProvider_ListEntries(
    JNIEnv* env, const std::string& directory, const jni_zero::JavaRef<jobject>& callback) {
  GetLocalPasswordStore(base::FilePath(directory)).ListEntries(base::BindOnce(
      [](jni_zero::ScopedJavaGlobalRef<jobject> callback, Snapshot snapshot) {
        auto* env = jni_zero::AttachCurrentThread();
        std::erase_if(snapshot.credentials, [](const auto& credential) {
          return !credential.primary_key || (!credential.blocked_by_user && !IsPassword(credential));
        });
        auto array = Java_ViumPasswordDataProvider_newMetadataEntries(
            env, static_cast<int32_t>(snapshot.credentials.size()));
        int index = 0;
        for (const auto& credential : snapshot.credentials) {
          Java_ViumPasswordDataProvider_insertMetadataEntry(env, array, index++,
              credential.primary_key->value(), credential.url, credential.username_value,
              credential.blocked_by_user);
        }
        base::android::RunObjectCallbackAndroid(callback,
            Java_ViumPasswordDataProvider_createMetadataEntries(env, snapshot.success, array));
      }, jni_zero::ScopedJavaGlobalRef<jobject>(callback)));
}

static void JNI_ViumPasswordDataProvider_ReadEntry(
    JNIEnv* env, const std::string& directory, int32_t id, const GURL& url,
    const std::u16string& username, const jni_zero::JavaRef<jobject>& callback) {
  GetLocalPasswordStore(base::FilePath(directory)).ReadEntry(id, url, username, base::BindOnce(
      [](jni_zero::ScopedJavaGlobalRef<jobject> callback, std::optional<StoredCredential> credential) {
        auto* env = jni_zero::AttachCurrentThread();
        jni_zero::ScopedJavaLocalRef<jobject> value;
        if (credential) {
          value = Java_PasswordStoreBridge_createPasswordStoreCredential(env, credential->url,
              credential->username_value, credential->password_value.value());
        }
        base::android::RunObjectCallbackAndroid(callback, value);
      }, jni_zero::ScopedJavaGlobalRef<jobject>(callback)));
}

static void JNI_ViumPasswordDataProvider_EditEntry(
    JNIEnv* env, const std::string& directory, int32_t id, const GURL& url,
    const std::u16string& old_username, const std::u16string& old_password,
    const std::u16string& username, const std::u16string& password,
    base::OnceCallback<void(bool)> complete) {
  if (password.empty() || password.size() > 4096 || username.size() > 1024) {
    std::move(complete).Run(false);
    return;
  }
  GetLocalPasswordStore(base::FilePath(directory)).EditEntry(id, url, old_username,
      PasswordString(std::u16string(old_password)), username,
      PasswordString(std::u16string(password)), std::move(complete));
}

static void JNI_ViumPasswordDataProvider_DeleteEntry(
    JNIEnv* env, const std::string& directory, int32_t id, const GURL& url,
    const std::u16string& username, bool blocked, base::OnceCallback<void(bool)> complete) {
  GetLocalPasswordStore(base::FilePath(directory)).DeleteEntry(id, url, username, blocked,
      std::move(complete));
}

static std::u16string JNI_ViumPasswordDataProvider_GetSavePromptTitle(bool update) {
  return l10n_util::GetStringUTF16(update ? IDS_UPDATE_PASSWORD : IDS_SAVE_PASSWORD);
}

static std::u16string JNI_ViumPasswordDataProvider_GetNeverSaveLabel() {
  return l10n_util::GetStringUTF16(IDS_PASSWORD_MESSAGE_NEVER_SAVE_MENU_ITEM);
}

static void JNI_ViumPasswordDataProvider_QuerySite(
    JNIEnv* env, const std::string& directory, const GURL& url,
    const jni_zero::JavaRef<jobject>& callback) {
  GetLocalPasswordStore(base::FilePath(directory)).QuerySite(url, base::BindOnce(
      [](jni_zero::ScopedJavaGlobalRef<jobject> callback, Snapshot snapshot) {
        auto* env = jni_zero::AttachCurrentThread();
        bool blocked = std::ranges::any_of(snapshot.credentials,
            [](const auto& credential) { return credential.blocked_by_user; });
        auto count = std::ranges::count_if(snapshot.credentials, IsPassword);
        auto array = Java_ViumPasswordDataProvider_newCredentials(env, static_cast<int32_t>(count));
        int index = 0;
        for (const auto& credential : snapshot.credentials) {
          if (!IsPassword(credential)) continue;
          Java_PasswordStoreBridge_insertCredential(env, array, index++, credential.url,
              credential.username_value, credential.password_value.value());
        }
        base::android::RunObjectCallbackAndroid(callback,
            Java_ViumPasswordDataProvider_createSiteCredentials(env, snapshot.success, blocked, array));
      }, jni_zero::ScopedJavaGlobalRef<jobject>(callback)));
}

static void JNI_ViumPasswordDataProvider_SaveSiteCredential(
    JNIEnv* env, const std::string& directory, const GURL& url, const GURL& action,
    const std::u16string& username, const std::u16string& password, bool update,
    const std::u16string& expected_password, base::OnceCallback<void(bool)> complete) {
  if (!IsSecureWebUrl(url) || !IsSecureWebUrl(action) || password.empty() ||
      username.size() > 1024 || password.size() > 4096 || expected_password.size() > 4096) {
    std::move(complete).Run(false);
    return;
  }
  StoredCredential credential;
  credential.url = url;
  credential.action = action;
  credential.signon_realm = password_manager::GetSignonRealm(url);
  credential.username_value = username;
  credential.password_value = PasswordString(std::u16string(password));
  credential.date_created = base::Time::Now();
  credential.date_last_used = credential.date_created;
  credential.date_password_modified = credential.date_created;
  credential.times_used_in_html_form = 1;
  GetLocalPasswordStore(base::FilePath(directory)).SaveSite(std::move(credential), update,
      PasswordString(std::u16string(expected_password)), std::move(complete));
}

static void JNI_ViumPasswordDataProvider_BlockSite(
    JNIEnv* env, const std::string& directory, const GURL& url,
    base::OnceCallback<void(bool)> complete) {
  GetLocalPasswordStore(base::FilePath(directory)).BlockSite(url, std::move(complete));
}

static void JNI_ViumPasswordDataProvider_ClearPasswordData(
    JNIEnv* env,
    const std::string& directory,
    int64_t begin,
    int64_t end,
    base::OnceCallback<void(bool)> complete) {
  ClearLocalPasswords(base::FilePath(directory), PasswordDataTime(begin),
                      PasswordDataTime(end), std::move(complete));
}

static void JNI_ViumPasswordDataProvider_CheckLocalPasswordHealth(
    JNIEnv* env,
    const std::string& directory,
    const jni_zero::JavaRef<jobject>& callback) {
  GetLocalPasswordStore(base::FilePath(directory))
      .CheckHealth(base::BindOnce(
          [](jni_zero::ScopedJavaGlobalRef<jobject> callback, HealthCounts counts) {
            base::android::RunObjectCallbackAndroid(
                callback, Java_ViumPasswordDataProvider_createHealthCounts(
                    jni_zero::AttachCurrentThread(), counts.compromised, counts.weak, counts.reused));
          },
          jni_zero::ScopedJavaGlobalRef<jobject>(callback)));
}

static void JNI_ViumPasswordDataProvider_GetPasswordDataSummary(
    JNIEnv* env,
    const std::string& directory,
    int64_t begin,
    int64_t end,
    base::OnceCallback<void(std::u16string)> complete) {
  GetLocalPasswordStore(base::FilePath(directory))
      .Summary(PasswordDataTime(begin), PasswordDataTime(end),
               std::move(complete));
}

void ClearLocalPasswords(const base::FilePath& directory,
                         base::Time begin,
                         base::Time end,
                         base::OnceCallback<void(bool)> callback) {
  GetLocalPasswordStore(directory).Clear(begin, end, std::move(callback));
}

}  // namespace vium

DEFINE_JNI(PasswordStoreBridge)
DEFINE_JNI(PasswordStoreCredential)
DEFINE_JNI(ViumPasswordDataProvider)

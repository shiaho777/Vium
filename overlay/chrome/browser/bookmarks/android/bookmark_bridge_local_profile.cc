#include "chrome/browser/bookmarks/android/bookmark_bridge.h"

#include <map>
#include <memory>
#include <string>
#include <utility>

#include "base/android/jni_android.h"
#include "base/android/jni_string.h"
#include "base/feature_list.h"
#include "base/files/file_path.h"
#include "base/files/file_util.h"
#include "base/functional/bind.h"
#include "base/memory/raw_ptr.h"
#include "base/no_destructor.h"
#include "base/sequence_checker.h"
#include "base/task/single_thread_task_runner.h"
#include "chrome/browser/bookmarks/android/local_bookmark_model.h"
#include "chrome/browser/bookmarks/profile_bookmark_client.h"
#include "chrome/browser/history/android/vium_profile_history.h"
#include "chrome/browser/partnerbookmarks/partner_bookmarks_reader.h"
#include "chrome/browser/partnerbookmarks/partner_bookmarks_shim.h"
#include "chrome/browser/profiles/android/vium_profile_crypto.h"
#include "chrome/browser/profiles/android/vium_profile_preferences.h"
#include "components/bookmarks/browser/bookmark_model.h"
#include "components/bookmarks/managed/managed_bookmark_service.h"
#include "components/favicon/android/large_icon_bridge.h"
#include "components/os_crypt/async/common/encryptor.h"
#include "components/prefs/pref_service.h"
#include "components/reading_list/core/dual_reading_list_model.h"
#include "components/signin/public/base/signin_switches.h"
#include "components/sync/model/data_type_store_service_impl.h"
#include "components/sync/model/wipe_model_upon_sync_disabled_behavior.h"
#include "components/sync_bookmarks/bookmark_sync_service.h"
#include "components/undo/bookmark_undo_service.h"

#include "chrome/browser/bookmarks/android/local_profile_jni/LocalBookmarkProfile_jni.h"

namespace {

std::unique_ptr<sync_bookmarks::BookmarkSyncService> CreateAccountBookmarks() {
  if (!base::FeatureList::IsEnabled(
          switches::kSyncEnableBookmarksInTransportMode)) {
    return nullptr;
  }
  return std::make_unique<sync_bookmarks::BookmarkSyncService>(
      syncer::WipeModelUponSyncDisabledBehavior::kAlways);
}

class LocalBookmarkClient final : public ProfileBookmarkClient {
 public:
  using ProfileBookmarkClient::ProfileBookmarkClient;

  void GetEncryptor(base::OnceCallback<
                    void(scoped_refptr<os_crypt_async::Encryptor>)> callback)
      override {
    vium::GetLocalProfileEncryptor(std::move(callback));
  }
};

class LocalBookmarkProfile {
 public:
  explicit LocalBookmarkProfile(base::FilePath directory)
      : directory_(std::move(directory)),
        prefs_(&vium::GetLocalProfilePreferences(directory_)),
        managed_bookmarks_(prefs_,
                           base::BindRepeating([] { return std::string(); })),
        partner_bookmarks_(prefs_),
        reading_list_store_(directory_, prefs_),
        reading_list_(reading_list::DualReadingListModel::CreateForStoreService(
            reading_list_store_)),
        local_bookmark_sync_(syncer::WipeModelUponSyncDisabledBehavior::kNever),
        account_bookmark_sync_(CreateAccountBookmarks()),
        bookmarks_(std::make_unique<LocalBookmarkClient>(
            prefs_, &managed_bookmarks_, &local_bookmark_sync_,
            account_bookmark_sync_.get(), &undo_service_,
            base::BindRepeating(&vium::GetLocalFaviconService, directory_),
            base::BindRepeating(&vium::FindLocalHistoryService, directory_))) {
    bookmarks_.Load(directory_);
    undo_service_.StartObservingBookmarkModel(&bookmarks_);
  }

  bookmarks::BookmarkModel& GetModel() { return bookmarks_; }

  BookmarkBridge* GetBridge(const base::android::JavaRef<jobject>& profile) {
    return BookmarkBridge::GetOrCreateForModel(
        bookmarks_,
        base::BindOnce(
            [](LocalBookmarkProfile* services,
               const base::android::JavaRef<jobject>& profile) {
              return std::make_unique<BookmarkBridge>(
                  profile, services->prefs_, &services->undo_service_,
                  &services->bookmarks_, &services->managed_bookmarks_,
                  services->reading_list_.get(), &services->partner_bookmarks_,
                  nullptr);
            },
            base::Unretained(this),
            base::android::ScopedJavaLocalRef<jobject>(profile)));
  }

  std::unique_ptr<PartnerBookmarksReader> CreatePartnerReader(
      const base::android::JavaRef<jobject>& profile) {
    return std::make_unique<PartnerBookmarksReader>(
        &partner_bookmarks_, base::SingleThreadTaskRunner::GetCurrentDefault(),
        base::BindRepeating(&vium::GetLocalFaviconService, directory_),
        base::BindRepeating(
            [](const base::android::JavaRef<jobject>& profile) {
              return favicon::GetLargeIconServiceForJavaContext(profile);
            },
            base::android::ScopedJavaGlobalRef<jobject>(profile)));
  }

 private:
  const base::FilePath directory_;
  const raw_ptr<PrefService> prefs_;
  BookmarkUndoService undo_service_;
  bookmarks::ManagedBookmarkService managed_bookmarks_;
  PartnerBookmarksShim partner_bookmarks_;
  syncer::DataTypeStoreServiceImpl reading_list_store_;
  std::unique_ptr<reading_list::DualReadingListModel> reading_list_;
  sync_bookmarks::BookmarkSyncService local_bookmark_sync_;
  std::unique_ptr<sync_bookmarks::BookmarkSyncService> account_bookmark_sync_;
  bookmarks::BookmarkModel bookmarks_;
};

class LocalBookmarkProfiles {
 public:
  LocalBookmarkProfile* Get(const base::FilePath& directory) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    CHECK(directory.IsAbsolute() && !directory.ReferencesParent());
    auto found = profiles_.find(directory);
    if (found != profiles_.end()) {
      return found->second.get();
    }
    if (!base::CreateDirectory(directory)) {
      return nullptr;
    }
    return profiles_.emplace(directory,
                             std::make_unique<LocalBookmarkProfile>(directory))
        .first->second.get();
  }

 private:
  SEQUENCE_CHECKER(sequence_checker_);
  std::map<base::FilePath, std::unique_ptr<LocalBookmarkProfile>> profiles_;
};

LocalBookmarkProfile* GetLocalBookmarkProfile(const base::FilePath& directory) {
  static base::NoDestructor<LocalBookmarkProfiles> profiles;
  return profiles->Get(directory);
}

LocalBookmarkProfile* GetLocalBookmarkProfile(
    JNIEnv* env,
    const base::android::JavaRef<jobject>& profile) {
  if (!profile) {
    return nullptr;
  }
  auto directory = Java_LocalBookmarkProfile_getDirectory(env, profile);
  if (!directory) {
    return nullptr;
  }
  return GetLocalBookmarkProfile(base::FilePath(
      base::android::ConvertJavaStringToUTF8(env, directory)));
}

}

namespace vium {

bookmarks::BookmarkModel* GetLocalBookmarkModel(const base::FilePath& directory) {
  auto* services = GetLocalBookmarkProfile(directory);
  return services ? &services->GetModel() : nullptr;
}

}

BookmarkBridge* GetBookmarkBridgeForJavaProfile(
    JNIEnv* env,
    const base::android::JavaRef<jobject>& profile) {
  auto* services = GetLocalBookmarkProfile(env, profile);
  if (!services) {
    return nullptr;
  }
  return services->GetBridge(
      Java_LocalBookmarkProfile_getOriginalProfile(env, profile));
}

std::unique_ptr<PartnerBookmarksReader>
CreatePartnerBookmarksReaderForJavaProfile(
    const base::android::JavaRef<jobject>& profile) {
  auto* env = base::android::AttachCurrentThread();
  auto* services = GetLocalBookmarkProfile(env, profile);
  return services ? services->CreatePartnerReader(profile) : nullptr;
}

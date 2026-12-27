#include "chrome/browser/bookmarks/android/bookmark_bridge.h"

#include <memory>

#include "base/android/jni_android.h"
#include "base/check.h"
#include "base/functional/bind.h"
#include "base/memory/raw_ref.h"
#include "base/scoped_observation.h"
#include "chrome/browser/bookmarks/bookmark_model_factory.h"
#include "chrome/browser/bookmarks/managed_bookmark_service_factory.h"
#include "chrome/browser/profiles/profile.h"
#include "chrome/browser/profiles/profile_observer.h"
#include "chrome/browser/reading_list/reading_list_model_factory.h"
#include "chrome/browser/signin/identity_manager_factory.h"
#include "chrome/browser/undo/bookmark_undo_service_factory.h"
#include "content/public/browser/browser_thread.h"

class BookmarkBridge::ChromiumProfileObservation
    : public ProfileObserver,
      public base::SupportsUserData::Data {
 public:
  ChromiumProfileObservation(Profile* profile, BookmarkBridge& bridge)
      : bridge_(bridge) {
    observation_.Observe(profile);
  }

  void OnProfileWillBeDestroyed(Profile*) override {
    bridge_->PrepareForProfileDestruction();
  }

 private:
  const raw_ref<BookmarkBridge> bridge_;
  base::ScopedObservation<Profile, ProfileObserver> observation_{this};
};

BookmarkBridge::BookmarkBridge(
    Profile* profile,
    bookmarks::BookmarkModel* model,
    bookmarks::ManagedBookmarkService* managed_bookmark_service,
    reading_list::DualReadingListModel* dual_reading_list_model,
    PartnerBookmarksShim* partner_bookmarks_shim,
    signin::IdentityManager* identity_manager)
    : BookmarkBridge(profile->GetJavaObject(), profile->GetPrefs(),
                     BookmarkUndoServiceFactory::GetForProfile(profile), model,
                     managed_bookmark_service, dual_reading_list_model,
                     partner_bookmarks_shim, identity_manager) {
  CHECK(identity_manager);
  profile_lifetime_observer_ =
      std::make_unique<ChromiumProfileObservation>(profile, *this);
}

BookmarkBridge* GetBookmarkBridgeForJavaProfile(
    JNIEnv*,
    const base::android::JavaRef<jobject>& java_profile) {
  CHECK_CURRENTLY_ON(content::BrowserThread::UI, base::NotFatalUntil::M161);
  Profile* profile = Profile::FromJavaObject(java_profile);
  if (!profile) {
    return nullptr;
  }

  Profile* original_profile = profile->GetOriginalProfile();
  bookmarks::BookmarkModel* model =
      BookmarkModelFactory::GetForBrowserContext(original_profile);
  if (!model) {
    return nullptr;
  }

  return BookmarkBridge::GetOrCreateForModel(
      *model,
      base::BindOnce(
          [](Profile* profile, bookmarks::BookmarkModel* model) {
            return std::make_unique<BookmarkBridge>(
                profile, model,
                ManagedBookmarkServiceFactory::GetForProfile(profile),
                ReadingListModelFactory::GetAsDualReadingListForBrowserContext(
                    profile),
                PartnerBookmarksShim::BuildForBrowserContext(profile),
                IdentityManagerFactory::GetForProfile(profile));
          },
          base::Unretained(original_profile), base::Unretained(model)));
}

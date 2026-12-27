#include "chrome/browser/partnerbookmarks/partner_bookmarks_reader.h"
#include "chrome/browser/partnerbookmarks/partner_bookmarks_shim.h"

#include <memory>
#include <utility>

#include "base/functional/bind.h"
#include "chrome/browser/favicon/favicon_service_factory.h"
#include "chrome/browser/favicon/large_icon_service_factory.h"
#include "chrome/browser/profiles/profile.h"
#include "content/public/browser/browser_task_traits.h"
#include "content/public/browser/browser_thread.h"

namespace {

const char kPartnerBookmarksShimUserDataKey[] = "partner_bookmarks_shim";

}

PartnerBookmarksShim* PartnerBookmarksShim::BuildForBrowserContext(
    content::BrowserContext* context) {
  CHECK_CURRENTLY_ON(content::BrowserThread::UI, base::NotFatalUntil::M161);
  if (!context) {
    return nullptr;
  }

  auto* shim = static_cast<PartnerBookmarksShim*>(
      context->GetUserData(kPartnerBookmarksShimUserDataKey));
  if (shim) {
    return shim;
  }

  auto owned_shim = std::make_unique<PartnerBookmarksShim>(
      Profile::FromBrowserContext(context)->GetPrefs());
  shim = owned_shim.get();
  context->SetUserData(kPartnerBookmarksShimUserDataKey, std::move(owned_shim));
  return shim;
}

void PartnerBookmarksShim::ClearInBrowserContextForTesting(
    content::BrowserContext* context) {
  CHECK_CURRENTLY_ON(content::BrowserThread::UI, base::NotFatalUntil::M161);
  context->RemoveUserData(kPartnerBookmarksShimUserDataKey);
}

std::unique_ptr<PartnerBookmarksReader>
CreatePartnerBookmarksReaderForJavaProfile(
    const base::android::JavaRef<jobject>& java_profile) {
  Profile* profile = Profile::FromJavaObject(java_profile);
  PartnerBookmarksShim* shim =
      PartnerBookmarksShim::BuildForBrowserContext(profile);
  if (!shim) {
    return nullptr;
  }

  return std::make_unique<PartnerBookmarksReader>(
      shim, content::GetUIThreadTaskRunner({}),
      base::BindRepeating(
          [](Profile* profile) {
            return FaviconServiceFactory::GetForProfile(
                profile, ServiceAccessType::EXPLICIT_ACCESS);
          },
          base::Unretained(profile)),
      base::BindRepeating(
          [](Profile* profile) {
            return LargeIconServiceFactory::GetForBrowserContext(profile);
          },
          base::Unretained(profile)));
}

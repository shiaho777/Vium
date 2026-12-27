#include "chrome/browser/android/favicon_helper.h"

#include "base/check.h"
#include "chrome/browser/favicon/favicon_service_factory.h"
#include "chrome/browser/favicon/history_ui_favicon_request_handler_factory.h"
#include "chrome/browser/profiles/profile.h"

FaviconHelper::ProfileServices FaviconHelper::GetProfileServices(
    const base::android::JavaRef<jobject>& java_profile,
    bool request_foreign) {
  Profile* profile = Profile::FromJavaObject(java_profile);
  DCHECK(profile || request_foreign);
  if (!profile) {
    return {};
  }

  ProfileServices services;
  services.off_the_record = profile->IsOffTheRecord();
  if (request_foreign) {
    services.history_ui_request_handler =
        HistoryUiFaviconRequestHandlerFactory::GetForBrowserContext(profile);
  } else {
    services.favicon_service = FaviconServiceFactory::GetForProfile(
        profile, ServiceAccessType::EXPLICIT_ACCESS);
    CHECK(services.favicon_service, base::NotFatalUntil::M161);
  }
  return services;
}

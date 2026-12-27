#include "base/functional/bind.h"
#include "chrome/browser/android/ntp/most_visited_sites_bridge.h"
#include "chrome/browser/history/history_service_factory.h"
#include "chrome/browser/ntp_tiles/chrome_most_visited_sites_factory.h"
#include "chrome/browser/profiles/profile.h"
#include "components/ntp_tiles/most_visited_sites.h"

MostVisitedSitesProfileServices GetMostVisitedSitesProfileServices(
    const base::android::JavaRef<jobject>& java_profile) {
  Profile* profile = Profile::FromJavaObject(java_profile);
  if (!profile || profile->IsOffTheRecord()) {
    return {};
  }
  return {
      ChromeMostVisitedSitesFactory::NewForProfile(profile),
      base::BindRepeating(
          [](Profile* profile) {
            return HistoryServiceFactory::GetForProfileIfExists(
                profile, ServiceAccessType::EXPLICIT_ACCESS);
          },
          profile),
  };
}

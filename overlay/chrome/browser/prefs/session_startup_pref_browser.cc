#include "chrome/browser/prefs/session_startup_pref.h"

#include "base/check.h"
#include "base/feature_list.h"
#include "build/build_config.h"
#include "chrome/browser/profiles/profile.h"
#include "chrome/browser/ui/ui_features.h"

#if BUILDFLAG(IS_ANDROID)
#include "base/android/device_info.h"
#include "chrome/browser/flags/android/chrome_feature_list.h"
#else
#include "chrome/browser/ui/startup/startup_tab.h"
#endif

void SessionStartupPref::RegisterProfilePrefs(
    user_prefs::PrefRegistrySyncable* registry) {
  RegisterProfilePrefs(registry, GetDefaultStartupType());
}

// static
SessionStartupPref::Type SessionStartupPref::GetDefaultStartupType() {
#if BUILDFLAG(IS_CHROMEOS)
  return SessionStartupPref::LAST;
#else
#if BUILDFLAG(IS_WIN) || BUILDFLAG(IS_LINUX) || BUILDFLAG(IS_MAC)
  if (features::kSetDefaultToContinueSession.Get()) {
    return SessionStartupPref::LAST;
  }
#elif BUILDFLAG(IS_ANDROID)
  // On Android desktop, restoring the last session is the default startup
  // behavior when the restore-on-startup pref is synced.
  if (base::android::device_info::is_desktop() &&
      base::FeatureList::IsEnabled(
          chrome::android::kSyncRestoreOnStartupPref)) {
    return SessionStartupPref::LAST;
  }
#endif
  return SessionStartupPref::DEFAULT;
#endif
}

// static
void SessionStartupPref::SetStartupPref(Profile* profile,
                                        const SessionStartupPref& pref) {
  CHECK(profile, base::NotFatalUntil::M163);
  SetStartupPref(profile->GetPrefs(), pref);
}

// static
SessionStartupPref SessionStartupPref::GetStartupPref(const Profile* profile) {
  CHECK(profile, base::NotFatalUntil::M163);

  // Guest sessions should not store any state, therefore they should never
  // trigger a restore during startup.
  return profile->IsGuestSession()
             ? SessionStartupPref(SessionStartupPref::DEFAULT)
             : GetStartupPref(profile->GetPrefs());
}

#if !BUILDFLAG(IS_ANDROID)
StartupTabs SessionStartupPref::ToStartupTabs() const {
  StartupTabs startup_tabs;
  for (const GURL& url : urls) {
    startup_tabs.emplace_back(
        url, type == LAST_AND_URLS
                 ? StartupTab::Type::kFromLastAndUrlsStartupPref
                 : StartupTab::Type::kNormal);
  }
  return startup_tabs;
}
#endif

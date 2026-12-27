#ifndef CHROME_COMMON_BREACHED_CREDENTIALS_PREF_NAMES_H_
#define CHROME_COMMON_BREACHED_CREDENTIALS_PREF_NAMES_H_

#include "build/build_config.h"

namespace prefs {

#if BUILDFLAG(IS_ANDROID)
// An integer count of how many account-level breached credentials were
// detected by GMSCore.
inline constexpr char kBreachedCredentialsCount[] =
    "profile.safety_hub_breached_credentials_count";
#endif  // BUILDFLAG(IS_ANDROID)

}  // namespace prefs

#endif

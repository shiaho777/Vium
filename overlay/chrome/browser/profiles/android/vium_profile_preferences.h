#ifndef CHROME_BROWSER_PROFILES_ANDROID_VIUM_PROFILE_PREFERENCES_H_
#define CHROME_BROWSER_PROFILES_ANDROID_VIUM_PROFILE_PREFERENCES_H_

namespace base {
class FilePath;
}

class PrefService;

namespace web_distiller {
class DistilledPagePrefs;
}

namespace vium {

PrefService& GetLocalProfilePreferences(const base::FilePath& directory);
web_distiller::DistilledPagePrefs& GetLocalDistilledPagePreferences(
    const base::FilePath& directory);

}

#endif

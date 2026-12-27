package org.chromium.chrome.browser.preferences;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.components.prefs.PrefService;
import org.chromium.components.user_prefs.UserPrefs;

@NullMarked
public final class ProfilePreferences {
    private ProfilePreferences() {}

    public static PrefService getForProfile(Profile profile) {
        return UserPrefs.get(profile);
    }

    public static PrefService getForStartup(Profile profile, boolean restoreByDefault) {
        return getForProfile(profile);
    }
}

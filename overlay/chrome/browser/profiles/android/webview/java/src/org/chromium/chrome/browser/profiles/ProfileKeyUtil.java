package org.chromium.chrome.browser.profiles;

import org.chromium.build.annotations.NullMarked;

@NullMarked
public final class ProfileKeyUtil {
    private ProfileKeyUtil() {}

    @Deprecated
    public static ProfileKey getLastUsedRegularProfileKey() {
        return ProfileManager.getLastUsedRegularProfile().getProfileKey();
    }
}

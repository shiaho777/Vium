package org.chromium.chrome.browser.incognito;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.incognito.IncognitoProfileDestroyer.Session;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.chrome.browser.tabmodel.IncognitoTabHostUtils;

@NullMarked
public final class ChromiumIncognitoProfileSession implements Session {
    private final Profile mProfile;

    private ChromiumIncognitoProfileSession(Profile profile) {
        mProfile = profile;
    }

    public static @Nullable Session fromProfile(@Nullable Profile profile) {
        return profile == null ? null : new ChromiumIncognitoProfileSession(profile);
    }

    @Override
    public boolean shutdownStarted() {
        return mProfile.shutdownStarted();
    }

    @Override
    public boolean hasOpenTabs() {
        return IncognitoTabHostUtils.doIncognitoTabsExistForProfile(mProfile);
    }

    @Override
    public boolean hasActiveModel() {
        return IncognitoTabHostUtils.isIncognitoTabModelActive(mProfile);
    }

    @Override
    public void destroyWhenAppropriate() {
        ProfileManager.destroyWhenAppropriate(mProfile);
    }
}

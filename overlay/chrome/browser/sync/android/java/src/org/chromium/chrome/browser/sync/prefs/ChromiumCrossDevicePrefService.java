package org.chromium.chrome.browser.sync.prefs;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.components.sync_preferences.cross_device_pref_tracker.CrossDevicePrefTracker;

@NullMarked
@ServiceImpl(CrossDevicePrefTrackerFactory.NativeBindings.class)
public final class ChromiumCrossDevicePrefService
        implements CrossDevicePrefTrackerFactory.NativeBindings {
    @Override
    public @Nullable CrossDevicePrefTracker getForProfile(Profile profile) {
        profile.ensureNativeInitialized();
        return CrossDevicePrefTrackerFactoryJni.get().getForProfile(profile);
    }
}

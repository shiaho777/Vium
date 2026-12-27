package org.chromium.components.sync_preferences.cross_device_pref_tracker;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(CrossDevicePrefTracker.NativeBindings.class)
public final class ChromiumCrossDevicePrefTracker implements CrossDevicePrefTracker.NativeBindings {
    @Override
    public CrossDevicePrefTracker.Natives get() {
        return CrossDevicePrefTrackerJni.get();
    }
}

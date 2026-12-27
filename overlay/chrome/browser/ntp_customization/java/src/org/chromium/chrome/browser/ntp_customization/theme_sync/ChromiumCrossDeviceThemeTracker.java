package org.chromium.chrome.browser.ntp_customization.theme_sync;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(CrossDeviceThemeTracker.NativeBindings.class)
public final class ChromiumCrossDeviceThemeTracker
        implements CrossDeviceThemeTracker.NativeBindings {
    @Override
    public CrossDeviceThemeTracker.Natives get() {
        return CrossDeviceThemeTrackerJni.get();
    }
}

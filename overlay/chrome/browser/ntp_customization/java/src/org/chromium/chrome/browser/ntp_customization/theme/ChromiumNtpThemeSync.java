package org.chromium.chrome.browser.ntp_customization.theme;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(NtpSyncedThemeBridge.NativeBindings.class)
public final class ChromiumNtpThemeSync implements NtpSyncedThemeBridge.NativeBindings {
    @Override
    public NtpSyncedThemeBridge.Natives get() {
        return NtpSyncedThemeBridgeJni.get();
    }
}

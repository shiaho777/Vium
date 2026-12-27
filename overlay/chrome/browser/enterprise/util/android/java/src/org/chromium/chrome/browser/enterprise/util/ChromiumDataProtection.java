package org.chromium.chrome.browser.enterprise.util;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(DataProtectionBridge.NativeBindings.class)
public final class ChromiumDataProtection implements DataProtectionBridge.NativeBindings {
    @Override
    public DataProtectionBridge.Natives get() {
        return DataProtectionBridgeJni.get();
    }
}

package org.chromium.chrome.browser.safety_hub;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(MagicStackBridge.NativeBindings.class)
public final class ChromiumMagicStackBridge implements MagicStackBridge.NativeBindings {
    @Override
    public MagicStackBridge.Natives get() {
        return MagicStackBridgeJni.get();
    }
}

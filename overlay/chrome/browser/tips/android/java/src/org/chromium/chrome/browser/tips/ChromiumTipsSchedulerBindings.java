package org.chromium.chrome.browser.tips;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(TipsSchedulerBridge.NativeBindings.class)
public final class ChromiumTipsSchedulerBindings implements TipsSchedulerBridge.NativeBindings {
    @Override
    public TipsSchedulerBridge.Natives get() {
        return TipsSchedulerBridgeJni.get();
    }
}

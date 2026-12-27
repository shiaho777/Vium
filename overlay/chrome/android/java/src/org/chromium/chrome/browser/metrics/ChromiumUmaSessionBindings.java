package org.chromium.chrome.browser.metrics;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(UmaSessionStats.NativeBindings.class)
public final class ChromiumUmaSessionBindings implements UmaSessionStats.NativeBindings {
    @Override
    public UmaSessionStats.Natives get() {
        return UmaSessionStatsJni.get();
    }
}

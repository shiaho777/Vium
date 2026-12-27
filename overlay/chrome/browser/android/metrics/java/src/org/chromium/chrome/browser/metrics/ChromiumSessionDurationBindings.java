package org.chromium.chrome.browser.metrics;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(AndroidSessionDurationsServiceState.NativeBindings.class)
public final class ChromiumSessionDurationBindings
        implements AndroidSessionDurationsServiceState.NativeBindings {
    @Override
    public AndroidSessionDurationsServiceState.Natives get() {
        return AndroidSessionDurationsServiceStateJni.get();
    }
}

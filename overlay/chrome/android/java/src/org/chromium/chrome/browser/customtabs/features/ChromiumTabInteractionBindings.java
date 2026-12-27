package org.chromium.chrome.browser.customtabs.features;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(TabInteractionRecorder.NativeBindings.class)
public final class ChromiumTabInteractionBindings implements TabInteractionRecorder.NativeBindings {
    @Override
    public TabInteractionRecorder.Natives get() {
        return TabInteractionRecorderJni.get();
    }
}

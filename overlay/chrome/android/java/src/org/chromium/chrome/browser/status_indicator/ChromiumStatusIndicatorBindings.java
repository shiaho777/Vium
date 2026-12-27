package org.chromium.chrome.browser.status_indicator;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(StatusIndicatorSceneLayer.NativeBindings.class)
public final class ChromiumStatusIndicatorBindings
        implements StatusIndicatorSceneLayer.NativeBindings {
    @Override
    public StatusIndicatorSceneLayer.Natives get() {
        return StatusIndicatorSceneLayerJni.get();
    }
}

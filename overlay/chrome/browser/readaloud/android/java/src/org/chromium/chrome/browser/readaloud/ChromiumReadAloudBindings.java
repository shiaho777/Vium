package org.chromium.chrome.browser.readaloud;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
public final class ChromiumReadAloudBindings {
    private ChromiumReadAloudBindings() {}

    @ServiceImpl(ReadAloudNativeBridge.NativeBindings.class)
    public static final class NativeBridgeProvider implements ReadAloudNativeBridge.NativeBindings {
        @Override
        public ReadAloudNativeBridge.Natives get() { return ReadAloudNativeBridgeJni.get(); }
    }

    @ServiceImpl(ReadAloudMiniPlayerSceneLayer.NativeBindings.class)
    public static final class SceneLayerProvider implements ReadAloudMiniPlayerSceneLayer.NativeBindings {
        @Override
        public ReadAloudMiniPlayerSceneLayer.Natives get() { return ReadAloudMiniPlayerSceneLayerJni.get(); }
    }
}

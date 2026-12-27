package org.chromium.chrome.browser.media;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(PictureInPictureWindowManagerBridge.NativeBindings.class)
public final class ChromiumPictureInPictureBindings
        implements PictureInPictureWindowManagerBridge.NativeBindings {
    @Override
    public PictureInPictureWindowManagerBridge.Natives get() {
        return PictureInPictureWindowManagerBridgeJni.get();
    }
}

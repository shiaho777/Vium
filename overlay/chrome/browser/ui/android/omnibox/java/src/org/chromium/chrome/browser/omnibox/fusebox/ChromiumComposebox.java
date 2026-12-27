package org.chromium.chrome.browser.omnibox.fusebox;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ComposeboxQueryControllerBridge.NativeBindings.class)
public final class ChromiumComposebox implements ComposeboxQueryControllerBridge.NativeBindings {
    @Override
    public ComposeboxQueryControllerBridge.Natives get() {
        return ComposeboxQueryControllerBridgeJni.get();
    }
}

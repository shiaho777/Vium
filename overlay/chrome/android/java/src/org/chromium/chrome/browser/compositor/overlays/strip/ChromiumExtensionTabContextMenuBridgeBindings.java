package org.chromium.chrome.browser.compositor.overlays.strip;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ExtensionTabContextMenuBridge.NativeBindings.class)
public final class ChromiumExtensionTabContextMenuBridgeBindings implements ExtensionTabContextMenuBridge.NativeBindings {
    @Override
    public ExtensionTabContextMenuBridge.Native get() {
        return ExtensionTabContextMenuBridgeJni.get();
    }
}

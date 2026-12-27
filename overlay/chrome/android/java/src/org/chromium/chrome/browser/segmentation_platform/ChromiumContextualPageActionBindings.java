package org.chromium.chrome.browser.segmentation_platform;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ContextualPageActionController.NativeBindings.class)
public final class ChromiumContextualPageActionBindings
        implements ContextualPageActionController.NativeBindings {
    @Override
    public ContextualPageActionController.Natives get() {
        return ContextualPageActionControllerJni.get();
    }
}

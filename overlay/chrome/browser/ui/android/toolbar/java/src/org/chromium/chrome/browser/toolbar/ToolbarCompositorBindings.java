package org.chromium.chrome.browser.toolbar;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.toolbar.bottom.ScrollingBottomViewSceneLayer;
import org.chromium.chrome.browser.toolbar.top.ResourceFactory;
import org.chromium.chrome.browser.toolbar.top.TopToolbarSceneLayer;

@NullMarked
public interface ToolbarCompositorBindings {
    @Nullable ToolbarCompositorBindings INSTANCE =
            ServiceLoaderUtil.maybeCreate(ToolbarCompositorBindings.class);

    ResourceFactory.Natives getResourceFactory();

    TopToolbarSceneLayer.Natives getTopToolbarSceneLayer();

    ScrollingBottomViewSceneLayer.Natives getBottomViewSceneLayer();

    static ToolbarCompositorBindings require() {
        var bindings = INSTANCE;
        if (bindings == null) throw new IllegalStateException("Missing native toolbar compositor");
        return bindings;
    }
}

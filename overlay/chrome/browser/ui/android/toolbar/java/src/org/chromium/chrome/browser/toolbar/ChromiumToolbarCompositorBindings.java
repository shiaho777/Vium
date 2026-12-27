package org.chromium.chrome.browser.toolbar;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.toolbar.bottom.ScrollingBottomViewSceneLayer;
import org.chromium.chrome.browser.toolbar.bottom.ScrollingBottomViewSceneLayerJni;
import org.chromium.chrome.browser.toolbar.top.ResourceFactory;
import org.chromium.chrome.browser.toolbar.top.ResourceFactoryJni;
import org.chromium.chrome.browser.toolbar.top.TopToolbarSceneLayer;
import org.chromium.chrome.browser.toolbar.top.TopToolbarSceneLayerJni;

@NullMarked
@ServiceImpl(ToolbarCompositorBindings.class)
public final class ChromiumToolbarCompositorBindings implements ToolbarCompositorBindings {
    @Override
    public ResourceFactory.Natives getResourceFactory() {
        return ResourceFactoryJni.get();
    }

    @Override
    public TopToolbarSceneLayer.Natives getTopToolbarSceneLayer() {
        return TopToolbarSceneLayerJni.get();
    }

    @Override
    public ScrollingBottomViewSceneLayer.Natives getBottomViewSceneLayer() {
        return ScrollingBottomViewSceneLayerJni.get();
    }
}

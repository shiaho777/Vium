package org.chromium.chrome.browser.compositor.scene_layer;

import android.content.Context;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.tab_ui.TabContentManager;

@NullMarked
@ServiceImpl(CompositorSceneLayers.class)
public final class ChromiumCompositorSceneLayers implements CompositorSceneLayers {
    @Override
    public StaticTabLayer createStaticTab(boolean canUseThumbnail) {
        return new StaticTabSceneLayer(canUseThumbnail);
    }

    @Override
    public SolidColorLayer createSolidColor() {
        return new SolidColorSceneLayer();
    }

    @Override
    public ToolbarSwipeLayer createToolbarSwipe(Context context, TabContentManager manager) {
        return new ToolbarSwipeSceneLayer(context, manager);
    }

    @Override
    public TabStripLayer createTabStrip(float density, long activityCreationUptimeMs) {
        return new TabStripSceneLayer(density, activityCreationUptimeMs);
    }
}

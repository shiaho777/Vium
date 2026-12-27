package org.chromium.chrome.browser.compositor.scene_layer;

import android.content.Context;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.cc.input.OffsetTag;
import org.chromium.chrome.browser.compositor.LayerTitleCache;
import org.chromium.chrome.browser.compositor.layouts.components.LayoutTab;
import org.chromium.chrome.browser.compositor.overlays.strip.StripLayoutGroupTitle;
import org.chromium.chrome.browser.compositor.overlays.strip.StripLayoutHelperManager;
import org.chromium.chrome.browser.compositor.overlays.strip.StripLayoutTab;
import org.chromium.chrome.browser.compositor.overlays.strip.StripLayoutTrailingButtonsCoordinator;
import org.chromium.chrome.browser.layouts.scene_layer.SceneLayer;
import org.chromium.chrome.browser.layouts.scene_layer.SceneOverlayLayer;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.tab_ui.TabContentManager;
import org.chromium.ui.modelutil.PropertyModel;
import org.chromium.ui.resources.ResourceManager;

@NullMarked
public interface CompositorSceneLayers {
    static CompositorSceneLayers requireInstance() {
        @Nullable CompositorSceneLayers layers =
                ServiceLoaderUtil.maybeCreate(CompositorSceneLayers.class);
        if (layers == null) throw new IllegalStateException("Native compositor is unavailable");
        return layers;
    }

    abstract class StaticTabLayer extends SceneLayer {
        public abstract void update(PropertyModel model);

        public abstract void setTabContentManager(TabContentManager manager);
    }

    abstract class SolidColorLayer extends SceneLayer {
        public abstract void setBackgroundColor(int color);
    }

    abstract class ToolbarSwipeLayer extends SceneLayer {
        public abstract void update(@Nullable LayoutTab tab, boolean isLeftTab, int backgroundColor);
    }

    abstract class TabStripLayer extends SceneOverlayLayer {
        public abstract void setProfile(Profile profile);

        public abstract void pushAndUpdateStrip(
                StripLayoutHelperManager layoutHelper,
                StripLayoutTrailingButtonsCoordinator buttons,
                LayerTitleCache titleCache,
                ResourceManager resourceManager,
                StripLayoutTab[] tabs,
                StripLayoutGroupTitle[] groups,
                float yOffset,
                int selectedTabId,
                int scrimColor,
                float scrimOpacity,
                float leftPaddingDp,
                float rightPaddingDp,
                float topPaddingDp);

        public abstract void updateOffsetTag(@Nullable OffsetTag offsetTag);
    }

    StaticTabLayer createStaticTab(boolean canUseThumbnail);

    SolidColorLayer createSolidColor();

    ToolbarSwipeLayer createToolbarSwipe(Context context, TabContentManager manager);

    TabStripLayer createTabStrip(float density, long activityCreationUptimeMs);
}

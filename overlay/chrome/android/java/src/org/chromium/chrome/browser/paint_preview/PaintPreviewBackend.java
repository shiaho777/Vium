package org.chromium.chrome.browser.paint_preview;

import org.chromium.base.Callback;
import org.chromium.base.ServiceLoaderUtil;
import org.chromium.base.lifetime.Destroyable;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.browser_controls.BrowserStateBrowserControlsVisibilityDelegate;
import org.chromium.chrome.browser.paint_preview.StartupPaintPreviewMetrics.PaintPreviewMetricsObserver;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab_ui.TabContentManager;
import org.chromium.chrome.browser.tabmodel.TabModelSelector;

import java.util.List;
import java.util.function.Supplier;

@NullMarked
public interface PaintPreviewBackend {
    record StartupRequest(
            Tab tab,
            BrowserStateBrowserControlsVisibilityDelegate controls,
            Runnable simulateProgressCompletion,
            Callback<Boolean> preventProgress,
            long activityCreationTime,
            List<PaintPreviewMetricsObserver> metricsObservers,
            Supplier<@Nullable TabContentManager> thumbnails) {}

    @Nullable Destroyable onRestoreCompleted(Profile profile, TabModelSelector selector, boolean audit);

    void showOnRestore(StartupRequest request);

    void showDemo(@Nullable Tab tab);

    static @Nullable PaintPreviewBackend get() {
        return Holder.INSTANCE;
    }

    final class Holder {
        private static final @Nullable PaintPreviewBackend INSTANCE =
                ServiceLoaderUtil.maybeCreate(PaintPreviewBackend.class);

        private Holder() {}
    }
}

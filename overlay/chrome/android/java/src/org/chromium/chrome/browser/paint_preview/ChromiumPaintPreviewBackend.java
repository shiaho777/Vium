package org.chromium.chrome.browser.paint_preview;

import org.chromium.base.lifetime.Destroyable;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.metrics.UmaUtils;
import org.chromium.chrome.browser.offlinepages.OfflinePageUtils;
import org.chromium.chrome.browser.page_load_metrics.PageLoadMetrics;
import org.chromium.chrome.browser.paint_preview.services.PaintPreviewTabServiceFactory;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tabmodel.TabModelSelector;
import org.chromium.content_public.browser.WebContents;

@NullMarked
@ServiceImpl(PaintPreviewBackend.class)
public final class ChromiumPaintPreviewBackend implements PaintPreviewBackend {
    @Override
    public @Nullable Destroyable onRestoreCompleted(
            Profile profile, TabModelSelector selector, boolean audit) {
        var service = PaintPreviewTabServiceFactory.getServiceInstance(profile);
        assert service != null;
        return service == null ? null : service.onRestoreCompleted(selector, audit);
    }

    @Override
    public void showOnRestore(StartupRequest request) {
        var preview = new StartupPaintPreview(
                request.tab(), request.controls(), request.simulateProgressCompletion(),
                request.preventProgress());
        preview.setActivityCreationTimestampMs(request.activityCreationTime());
        preview.setShouldRecordFirstPaint(
                () -> UmaUtils.hasComeToForegroundWithNative()
                        && !UmaUtils.hasComeToBackgroundWithNative());
        preview.setIsOfflinePage(() -> OfflinePageUtils.isOfflinePage(request.tab()));
        for (var observer : request.metricsObservers()) preview.addMetricsObserver(observer);
        PageLoadMetrics.Observer observer = new PageLoadMetrics.Observer() {
            @Override
            public void onFirstMeaningfulPaint(
                    WebContents webContents,
                    long navigationId,
                    long navigationStartMicros,
                    long firstMeaningfulPaintMs) {
                preview.onWebContentsFirstMeaningfulPaint(webContents);
            }
        };
        PageLoadMetrics.addObserver(observer, true);
        preview.show(() -> PageLoadMetrics.removeObserver(observer));
    }

    @Override
    public void showDemo(@Nullable Tab tab) {
        DemoPaintPreview.showForTab(tab);
    }
}

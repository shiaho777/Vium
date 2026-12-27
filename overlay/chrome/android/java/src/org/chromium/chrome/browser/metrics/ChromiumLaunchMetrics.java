package org.chromium.chrome.browser.metrics;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.content_public.browser.WebContents;

@NullMarked
@ServiceImpl(LaunchMetrics.EngineDelegate.class)
public final class ChromiumLaunchMetrics implements LaunchMetrics.EngineDelegate {
    @Override
    public void recordShortcutEngagement(String url, WebContents webContents) {
        LaunchMetricsJni.get().recordShortcutEngagement(url, webContents);
    }
}

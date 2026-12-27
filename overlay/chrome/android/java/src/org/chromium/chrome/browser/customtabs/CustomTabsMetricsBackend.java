package org.chromium.chrome.browser.customtabs;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.tab.Tab;

@NullMarked
public interface CustomTabsMetricsBackend {
    void setFirstCctPageLoadForPasswords(Tab tab);

    void recordCustomTabSession(
            long time,
            @Nullable String packageName,
            long sessionDuration,
            boolean wasUserClosed,
            boolean isPartialCct);

    static @Nullable CustomTabsMetricsBackend get() {
        return ServiceLoaderUtil.maybeCreate(CustomTabsMetricsBackend.class);
    }
}

package org.chromium.chrome.browser.customtabs;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.tab.Tab;

@NullMarked
@ServiceImpl(CustomTabsMetricsBackend.class)
public final class ChromiumCustomTabsMetricsBackend implements CustomTabsMetricsBackend {
    @Override
    public void setFirstCctPageLoadForPasswords(Tab tab) {
        CustomTabAuthUrlHeuristicsJni.get().setFirstCctPageLoadForPasswords(tab);
    }

    @Override
    public void recordCustomTabSession(
            long time,
            @Nullable String packageName,
            long sessionDuration,
            boolean wasUserClosed,
            boolean isPartialCct) {
        CustomTabsOpenTimeRecorderJni.get()
                .recordCustomTabSession(
                        time, packageName, sessionDuration, wasUserClosed, isPartialCct);
    }
}

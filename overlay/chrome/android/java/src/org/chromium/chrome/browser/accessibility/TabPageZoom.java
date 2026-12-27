package org.chromium.chrome.browser.accessibility;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.ActivityTabProvider;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.components.browser_ui.accessibility.PageZoomManagerDelegate.LocalZoomTarget;
import org.chromium.components.browser_ui.accessibility.PageZoomUtils;
import org.chromium.components.browser_ui.accessibility.ZoomEventsObserver;
import org.chromium.content_public.browser.HostZoomMap;
import org.chromium.content_public.browser.HostZoomPreferences;

@NullMarked
public final class TabPageZoom {
    private TabPageZoom() {}

    public static @Nullable LocalZoomTarget getLocalZoomTarget(@Nullable Tab tab) {
        if (tab == null || tab.isNativePage()) return null;
        if (!(tab.getProfile() instanceof HostZoomPreferences.Provider profile)) return null;
        String host = tab.getPageSession().getPageZoomHost();
        return host == null ? null : new LocalZoomTarget(profile.getHostZoomPreferences(), host);
    }

    public static double getScale(HostZoomPreferences preferences, String host) {
        double level = HostZoomMap.getAdjustedZoomLevel(preferences.getZoomLevelForHost(host));
        return PageZoomUtils.convertZoomFactorToZoomLevel(level);
    }

    public static Runnable observeActiveProfile(
            ActivityTabProvider tabs, ZoomEventsObserver observer) {
        var tabObserver =
                new Callback<@Nullable Tab>() {
                    private @Nullable HostZoomPreferences mPreferences;
                    private long mSubscription;

                    @Override
                    public void onResult(@Nullable Tab tab) {
                        var profile = tab == null ? null : tab.getProfile();
                        var next =
                                profile instanceof HostZoomPreferences.Provider provider
                                        ? provider.getHostZoomPreferences()
                                        : null;
                        if (next == mPreferences) return;
                        var previous = mPreferences;
                        if (previous != null) previous.removeZoomLevelObserver(mSubscription);
                        mPreferences = next;
                        if (next != null) {
                            mSubscription =
                                    next.addZoomLevelObserver(
                                            change ->
                                                    observer.onZoomLevelChanged(
                                                            change.host, change.zoomLevel));
                        }
                    }
                };
        tabs.asObservable().addSyncObserverAndCallIfNonNull(tabObserver);
        return () -> {
            tabs.asObservable().removeObserver(tabObserver);
            tabObserver.onResult(null);
        };
    }
}

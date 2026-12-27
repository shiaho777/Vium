package org.chromium.chrome.browser.download;

import static org.chromium.build.NullUtil.assumeNonNull;

import android.content.Context;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.offlinepages.DownloadUiActionFlags;
import org.chromium.chrome.browser.offlinepages.OfflinePageBridge;
import org.chromium.chrome.browser.offlinepages.OfflinePageOrigin;
import org.chromium.chrome.browser.offlinepages.OfflinePageUtils;
import org.chromium.chrome.browser.offlinepages.RequestCoordinatorBridge;
import org.chromium.chrome.browser.offlinepages.downloads.OfflinePageDownloadBridge;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.content_public.browser.LoadUrlParams;
import org.chromium.url.GURL;

@NullMarked
public final class OfflinePageDownloadBackend {
    private OfflinePageDownloadBackend() {}

    public static void initializeNotifications() {
        OfflinePageDownloadBridge.getInstance();
    }

    public static void onPageLoadFailedOffline(Tab tab, String url, long failureId) {}

    public static void onNavigationCommitted(Tab tab, String url) {}

    public static void onPageLoadFinished(Tab tab, String url) {}

    public static void onTabHidden(Tab tab) {}

    public static void onTabClosureCommitted(Tab tab) {}

    public static void onTabClosed(Tab tab) {}

    public static Runnable observeBookmarkArchives(Context context, @Nullable Profile profile) {
        return () -> {};
    }

    public static void prepareArchiveIntent(
            Context context, Profile profile, String url, Callback<@Nullable LoadUrlParams> callback) {
        OfflinePageUtils.getLoadUrlParamsForOpeningMhtmlFileOrContent(
                url, callback::onResult, profile);
    }

    public static boolean showsDownloadButtonOnErrorPage(Tab tab) {
        var bridge = OfflinePageBridge.getForProfile(tab.getProfile());
        return bridge != null && bridge.isShowingDownloadButtonInErrorPage(tab.getWebContents());
    }

    public static boolean canSavePage(GURL url) {
        return OfflinePageBridge.canSavePage(url);
    }

    public static void saveSuggestion(
            Context context, Profile profile, @Nullable Tab tab, String url) {
        if (tab != null) {
            var bridge = assumeNonNull(OfflinePageBridge.getForProfile(profile));
            bridge.scheduleDownload(
                    tab.getWebContents(),
                    OfflinePageBridge.NTP_SUGGESTIONS_NAMESPACE,
                    url,
                    DownloadUiActionFlags.ALL);
        } else {
            var bridge = assumeNonNull(RequestCoordinatorBridge.getForProfile(profile));
            bridge.savePageLater(url, OfflinePageBridge.NTP_SUGGESTIONS_NAMESPACE, true);
        }
    }

    static boolean download(Context context, Tab tab, boolean fromAppMenu) {
        var origin = new OfflinePageOrigin(context, tab);
        if (tab.isShowingErrorPage() && !tab.isIncognito()) {
            var bridge = assumeNonNull(OfflinePageBridge.getForProfile(tab.getProfile()));
            bridge.scheduleDownload(
                    tab.getWebContents(),
                    OfflinePageBridge.ASYNC_NAMESPACE,
                    tab.getUrl().getSpec(),
                    DownloadUiActionFlags.PROMPT_DUPLICATE,
                    origin);
        } else {
            OfflinePageDownloadBridge.startDownload(tab, origin, fromAppMenu);
        }
        return true;
    }

    static boolean canDownload(Tab tab) {
        if (!OfflinePageBridge.canSavePage(tab.getUrl())) return false;
        if (tab.isShowingErrorPage()) {
            return showsDownloadButtonOnErrorPage(tab);
        }
        return !OfflinePageUtils.isOfflinePage(tab);
    }
}

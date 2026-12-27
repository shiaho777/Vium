package org.chromium.chrome.browser.offlinepages;

import android.app.Activity;
import android.content.Context;

import org.chromium.base.Callback;
import org.chromium.base.ResettersForTesting;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.bookmarks.BookmarkModel;
import org.chromium.chrome.browser.bookmarks.BookmarkModelObserver;
import org.chromium.chrome.browser.download.DownloadUtils;
import org.chromium.chrome.browser.download.OfflinePageDownloadBackend;
import org.chromium.chrome.browser.download.items.PageArchiveStore;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tabmodel.TabClosingSource;
import org.chromium.chrome.browser.tabmodel.TabModelSelector;
import org.chromium.chrome.browser.tabmodel.TabModelSelectorTabModelObserver;
import org.chromium.chrome.browser.ui.messages.snackbar.SnackbarManager;
import org.chromium.chrome.browser.ui.messages.snackbar.SnackbarManager.SnackbarController;
import org.chromium.components.bookmarks.BookmarkId;
import org.chromium.components.bookmarks.BookmarkItem;
import org.chromium.components.browser_ui.share.ShareParams;
import org.chromium.content_public.browser.LoadUrlParams;
import org.chromium.content_public.browser.WebContents;
import org.chromium.net.NetworkChangeNotifier;

@NullMarked
public final class OfflinePageUtils {
    private static @Nullable Internal sForTesting;

    public interface Internal {
        boolean isConnected();
        boolean isOfflinePage(@Nullable Tab tab);
        boolean isShowingOfflinePreview(Tab tab);
        void showReloadSnackbar(
                Context context, SnackbarManager manager, SnackbarController controller, int tabId);
    }

    private OfflinePageUtils() {}

    public static void setInstanceForTesting(Internal instance) {
        var previous = sForTesting;
        sForTesting = instance;
        ResettersForTesting.register(() -> sForTesting = previous);
    }

    public static boolean isConnected() {
        return sForTesting == null ? NetworkChangeNotifier.isOnline() : sForTesting.isConnected();
    }

    public static boolean isOfflinePage(@Nullable Tab tab) {
        if (sForTesting != null) return sForTesting.isOfflinePage(tab);
        return tab != null && tab.getPageSession().getActiveOfflineDocument() != null;
    }

    public static boolean isShowingTrustedOfflineTab(Tab tab) {
        return isOfflinePage(tab);
    }

    public static boolean isShowingOfflinePreview(Tab tab) {
        return sForTesting != null && sForTesting.isShowingOfflinePreview(tab);
    }

    public static void showOfflineSnackbarIfNecessary(Tab tab) {
        OfflinePageTabObserver.addObserverForTab(tab);
    }

    public static void showReloadSnackbar(
            Context context, SnackbarManager manager, SnackbarController controller, int tabId) {
        if (sForTesting != null) {
            sForTesting.showReloadSnackbar(context, manager, controller, tabId);
            return;
        }
        OfflinePageUi.showReloadSnackbar(context, manager, controller, tabId);
    }

    public static boolean isShowingLocalArchive(Tab tab) {
        return LocalOfflinePageSharing.isShowingArchive(tab);
    }

    public static void maybeShareOfflinePage(
            @Nullable Tab tab, Callback<@Nullable ShareParams> callback) {
        if (tab != null && tab.isInitialized() && isShowingLocalArchive(tab)) {
            LocalOfflinePageSharing.share(tab, callback);
        } else {
            callback.onResult(null);
        }
    }

    public static @Nullable OfflinePageInfo getRendererOfflinePageInfo(WebContents webContents) {
        return null;
    }

    public static void reload(WebContents webContents, OfflinePageLoadUrlDelegate loadUrlDelegate) {
        loadUrlDelegate.loadUrl(new LoadUrlParams(webContents.getVisibleUrl().getSpec()));
    }

    public interface OfflinePageLoadUrlDelegate {
        void loadUrl(LoadUrlParams params);
    }

    public static final class WebContentsOfflinePageLoadUrlDelegate
            implements OfflinePageLoadUrlDelegate {
        private final WebContents mWebContents;

        public WebContentsOfflinePageLoadUrlDelegate(WebContents webContents) {
            mWebContents = webContents;
        }

        @Override
        public void loadUrl(LoadUrlParams params) {
            mWebContents.getNavigationController().loadUrl(params);
        }
    }

    public static final class TabOfflinePageLoadUrlDelegate implements OfflinePageLoadUrlDelegate {
        private final Tab mTab;

        public TabOfflinePageLoadUrlDelegate(Tab tab) {
            mTab = tab;
        }

        @Override
        public void loadUrl(LoadUrlParams params) {
            mTab.loadUrl(params);
        }
    }

    public static void observeTabModelSelector(Activity activity, TabModelSelector selector) {
        OfflinePageUi.trackClosures(
                activity,
                new TabModelSelectorTabModelObserver(selector) {
                    @Override
                    public void onFinishingTabClosure(Tab tab, @TabClosingSource int closingSource) {
                        if (!tab.isIncognito()) OfflinePageDownloadBackend.onTabClosureCommitted(tab);
                    }
                });
    }

    public static void saveBookmarkOffline(@Nullable BookmarkId id, Tab tab) {
        if (id == null) return;
        var profile = tab.getProfile();
        var url = tab.getUrl();
        var session = tab.getPageSession();
        if (profile.isOffTheRecord()
                || tab.isClosing()
                || tab.isDestroyed()
                || tab.isShowingErrorPage()
                || !OfflinePageDownloadBackend.canSavePage(url)
                || !session.canSaveOfflinePage()
                || DownloadUtils.isDownloadRestrictedByPolicy(profile)) {
            return;
        }
        var model = BookmarkModel.getForProfile(profile);
        if (!matchesBookmarkUrl(model, id, url.getSpec())) return;
        PageArchiveStore.saveBookmark(
                tab.getContext().getApplicationContext(),
                session,
                profile.getBaseName(),
                tab.getTitle(),
                url.getSpec(),
                id.toString(),
                () -> matchesBookmarkUrl(model, id, url.getSpec())
                        && !DownloadUtils.isDownloadRestrictedByPolicy(profile));
    }

    public static boolean matchesBookmarkUrl(BookmarkModel model, BookmarkId id, String url) {
        if (!model.isBookmarkModelLoaded()) return false;
        var item = model.getBookmarkById(id);
        return item != null
                && !item.isFolder()
                && PageArchiveStore.withoutFragment(item.getUrl().getSpec())
                        .equals(PageArchiveStore.withoutFragment(url));
    }

    public static Runnable observeBookmarkArchives(Context context, @Nullable Profile profile) {
        if (profile == null) return () -> {};
        var original = profile.getOriginalProfile();
        var model = BookmarkModel.getForProfile(original);
        var application = context.getApplicationContext();
        var observer = new BookmarkModelObserver() {
            @Override
            public void bookmarkNodeRemoved(
                    BookmarkItem parent, int oldIndex, BookmarkItem node, boolean extensiveChanges) {
                if (node.isFolder()) {
                    removeOrphanedArchives();
                } else {
                    removeOldArchive(node, null);
                }
            }

            @Override
            public void bookmarkNodeChanged(BookmarkItem node) {
                if (!node.isFolder()) removeOldArchive(node, node.getUrl().getSpec());
            }

            @Override
            public void bookmarkAllUserNodesRemoved() {
                removeOrphanedArchives();
            }

            @Override
            public void bookmarkModelLoaded() {
                removeOrphanedArchives();
            }

            private void removeOrphanedArchives() {
                PageArchiveStore.removeUnmatchedBookmarkArchives(
                        application, original.getBaseName(),
                        (encodedId, url) -> !model.isBookmarkModelLoaded()
                                || matchesBookmarkUrl(
                                        model, BookmarkId.getBookmarkIdFromString(encodedId), url));
            }

            private void removeOldArchive(BookmarkItem node, @Nullable String currentUrl) {
                PageArchiveStore.removeBookmarkArchive(
                        application, original.getBaseName(), node.getId().toString(), currentUrl);
            }

            @Override
            public void bookmarkModelChanged() {}
        };
        model.addObserver(observer);
        return () -> model.removeObserver(observer);
    }
}

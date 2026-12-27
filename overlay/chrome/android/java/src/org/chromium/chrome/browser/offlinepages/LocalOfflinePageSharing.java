package org.chromium.chrome.browser.offlinepages;

import android.net.Uri;

import org.chromium.base.Callback;
import org.chromium.base.Log;
import org.chromium.base.metrics.RecordUserAction;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.FileProviderHelper;
import org.chromium.chrome.browser.download.items.OfflineContentAggregatorFactory;
import org.chromium.chrome.browser.download.items.PageArchiveStore;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.components.browser_ui.share.ShareParams;

@NullMarked
final class LocalOfflinePageSharing {
    private static final String TAG = "LocalOfflineShare";

    private LocalOfflinePageSharing() {}

    static boolean isShowingArchive(Tab tab) {
        return OfflineContentAggregatorFactory.usesPlatformDownloads()
                && !tab.isIncognito()
                && (tab.getPageSession().getActiveOfflineDocument() != null
                        || (tab.isNativePage()
                                && PageArchiveStore.isArchiveUrl(
                                        tab.getContext(), tab.getUrl().getSpec())));
    }

    static void share(Tab tab, Callback<@Nullable ShareParams> callback) {
        var window = tab.getWindowAndroid();
        if (window == null) {
            callback.onResult(null);
            return;
        }
        var context = tab.getContext().getApplicationContext();
        var pageUrl = tab.getUrl();
        var document = tab.getPageSession().getActiveOfflineDocument();
        var archive = document == null ? Uri.parse(pageUrl.getSpec()) : document.uri();
        var profile = tab.getProfile();
        String profileName = profile.getBaseName();
        PostTask.postTask(
                TaskTraits.USER_VISIBLE_MAY_BLOCK,
                () -> {
                    var details = PageArchiveStore.readArchive(context, archive, profileName);
                    Uri shareUri = null;
                    if (details != null) {
                        var file = details.privateFile();
                        try {
                            shareUri = file == null ? archive
                                    : new FileProviderHelper().getContentUriFromFile(file);
                        } catch (RuntimeException failure) {
                            Log.w(TAG, "Could not share the local archive", failure);
                        }
                    }
                    Uri selected = shareUri;
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> {
                                if (details == null
                                        || selected == null
                                        || tab.isDestroyed()
                                        || tab.getWindowAndroid() != window
                                        || tab.getProfile() != profile
                                        || tab.getPageSession().getActiveOfflineDocument() != document
                                        || !tab.getUrl().equals(pageUrl)) {
                                    callback.onResult(null);
                                    return;
                                }
                                RecordUserAction.record("OfflinePages.Sharing.SharePageFromOverflowMenu");
                                String source = details.sourceUrl();
                                callback.onResult(
                                        new ShareParams.Builder(
                                                        window,
                                                        details.title(),
                                                        source == null ? "" : source)
                                                .setOfflineUri(selected)
                                                .build());
                            });
                });
    }
}

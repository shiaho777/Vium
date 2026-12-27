package org.chromium.chrome.browser.engine;

import android.graphics.Bitmap;
import android.view.KeyEvent;
import android.view.View;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.components.find_in_page.FindNotificationDetails;

@NullMarked
public interface PageLoadObserver {
    default void onLoadStarted(boolean toDifferentDocument) {}

    default void onLoadStopped() {}

    default void onPageLoadStarted(String url) {}

    default void onPageLoadFinished(String url) {}

    default void onPageLoadFailed(String url) {}

    default void onPageLoadFailedOffline(String url) {}

    default void onPageLoadFailedOffline(String url, long failureId) {
        onPageLoadFailedOffline(url);
    }

    default void onOfflineArchiveShown(String url) {}

    default void onPageLoadProgressChanged(float progress) {}

    default void onPageTitleChanged(String title) {}

    default void onPageTitleChanged(@Nullable String url, String title) {
        onPageTitleChanged(title);
    }

    default void onPageFaviconChanged(String url, Bitmap favicon) {}

    default void onPageThemeColorChanged(int color) {}

    default void onPageSecurityStateChanged() {}

    default void onPageVerticalScroll(int deltaY) {}

    default void onPageVerticalScrollEnded() {}

    default void onPageScrollOffsetChanged() {}

    default boolean onPageKeyEvent(KeyEvent event) {
        return false;
    }

    default boolean onPageUnhandledKeyEvent(KeyEvent event) {
        return false;
    }

    default void onFindResultAvailable(FindNotificationDetails result) {}

    default boolean suppressPageJavaScriptDialogs() {
        return false;
    }

    default void onPageJavaScriptDialogRequested(PageJavaScriptDialogRequest request) {
        request.respond(null);
    }

    default void onPageJavaScriptDialogCanceled(PageJavaScriptDialogRequest request) {}

    default void onPageHttpAuthRequested(PageHttpAuthRequest request) {
        request.cancel();
    }

    default void onPageHttpAuthFinished(PageHttpAuthRequest request) {}

    default void onPagePermissionRequested(PagePermissionRequest request) {
        request.respond(PagePermissionRequest.Decision.DISMISS);
    }

    default void onPagePermissionRequestCanceled(PagePermissionRequest request) {}

    default void onPageFileChooserRequested(PageFileChooserRequest request) {
        request.respond(null);
    }

    default void onPageFileChooserCanceled(PageFileChooserRequest request) {}

    default void onPageDownloadRequested(PageDownloadRequest request) {}

    default void onPageLinkContextMenuRequested(PageLinkContextMenu menu) {}

    default boolean onPageWindowRequested(PageWindowRequest request) {
        return false;
    }

    default void onPageWindowCloseRequested() {}

    default boolean onPageFullscreenRequested(View view) {
        return false;
    }

    default void onPageFullscreenExited(View view) {}

    default void onPrimaryNavigationStarted(PrimaryPageNavigation navigation) {}

    default void onPrimaryNavigationFinished(PrimaryPageNavigation navigation) {}
}

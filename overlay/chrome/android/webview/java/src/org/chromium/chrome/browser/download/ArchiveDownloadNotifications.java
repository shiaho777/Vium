package org.chromium.chrome.browser.download;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.Browser;

import org.chromium.base.IntentUtils;
import org.chromium.base.Log;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.IntentHandler;
import org.chromium.chrome.browser.document.ChromeLauncherActivity;
import org.chromium.chrome.browser.download.items.OfflineContentAggregatorFactory;
import org.chromium.chrome.browser.download.items.PageArchiveStore;
import org.chromium.chrome.browser.notifications.NotificationUmaTracker;
import org.chromium.components.browser_ui.notifications.PendingIntentProvider;
import org.chromium.components.offline_items_collection.ContentId;
import org.chromium.components.offline_items_collection.OfflineItem;
import org.chromium.components.offline_items_collection.OfflineItemState;
import org.chromium.ui.permissions.ContextualNotificationPermissionRequester;

import java.util.function.BooleanSupplier;

@NullMarked
final class ArchiveDownloadNotifications {
    private static final String TAG = "ArchiveNotification";

    private ArchiveDownloadNotifications() {}

    record AutoFetchOrigin(int tabId, String url, @Nullable String pageTitle) {}

    static void requestPermission() {
        var requester = ContextualNotificationPermissionRequester.getInstance();
        if (requester != null) requester.requestPermissionIfNeeded();
    }

    static void post(
            Context context,
            Uri uri,
            @Nullable AutoFetchOrigin origin,
            BooleanSupplier current,
            Runnable onComplete) {
        var manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) {
            onComplete.run();
            return;
        }
        if (origin != null && PageArchiveStore.isPrivateArchiveUrl(context, uri.toString())) {
            if (current.getAsBoolean()) postNotification(context, manager, uri, null, origin);
            onComplete.run();
            return;
        }
        OfflineContentAggregatorFactory.getPublishedArchive(
                uri,
                item -> {
                    if (current.getAsBoolean()
                            && item != null
                            && item.id != null
                            && item.state == OfflineItemState.COMPLETE
                            && item.isOpenable) {
                        postNotification(context, manager, uri, item, origin);
                    }
                    onComplete.run();
                });
    }

    private static void postNotification(
            Context context,
            NotificationManager manager,
            Uri uri,
            @Nullable OfflineItem item,
            @Nullable AutoFetchOrigin origin) {
        try {
            int notificationId = OfflineContentAggregatorFactory.ARCHIVE_NOTIFICATION_ID;
            boolean privateArchive = PageArchiveStore.isPrivateArchiveUrl(context, uri.toString());
            var intent = new Intent(context, ChromeLauncherActivity.class)
                    .setAction(Intent.ACTION_VIEW)
                    .setDataAndType(uri, PageArchiveStore.MIME_TYPE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (privateArchive) {
                IntentUtils.addTrustedIntentExtras(intent);
            } else {
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            if (origin != null) {
                intent.putExtra(Browser.EXTRA_APPLICATION_ID, context.getPackageName());
                intent.putExtra(IntentHandler.TabOpenType.REUSE_TAB_MATCHING_ID_STRING, origin.tabId());
                intent.putExtra(IntentHandler.TabOpenType.REUSE_TAB_ORIGINAL_URL_STRING, origin.url());
            }
            var tap = PendingIntentProvider.getActivity(
                                    context, notificationId, intent, PendingIntent.FLAG_UPDATE_CURRENT)
                            .getPendingIntent();
            String tag = uri.toString();
            @Nullable Notification notification;
            if (origin != null) {
                notification = WebViewAutoFetchNotifier.buildCompletion(
                        context, tag, notificationId, origin.pageTitle(),
                        item == null ? null : item.title, tap);
            } else if (item != null && item.id != null) {
                notification = buildDownloadCompletion(context, tag, notificationId, item.id, item, tap);
            } else {
                return;
            }
            if (notification == null) return;
            manager.notify(tag, notificationId, notification);
            NotificationUmaTracker.getInstance()
                    .onNotificationShown(
                            origin != null ? NotificationUmaTracker.SystemNotificationType.OFFLINE_PAGES
                                    : NotificationUmaTracker.SystemNotificationType.DOWNLOAD_PAGES,
                            notification);
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not post archive download notification", failure);
        }
    }

    private static @Nullable Notification buildDownloadCompletion(
            Context context,
            String tag,
            int notificationId,
            ContentId id,
            OfflineItem item,
            PendingIntent tap) {
        var update = new DownloadUpdate.Builder()
                .setContentId(id)
                .setFileName(item.title)
                .setNotificationId(notificationId)
                .setIsOpenable(true)
                .setTotalBytes(item.totalSizeBytes)
                .setIcon(
                        BitmapFactory.decodeResource(
                                context.getResources(), R.drawable.offline_pin))
                .build();
        return DownloadNotificationFactory.buildArchiveCompletionNotification(
                context, update, tag, tap);
    }
}

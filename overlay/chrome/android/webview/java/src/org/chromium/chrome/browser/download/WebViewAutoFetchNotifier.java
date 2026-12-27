package org.chromium.chrome.browser.download;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.chromium.base.Log;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.notifications.NotificationUmaTracker;
import org.chromium.chrome.browser.notifications.NotificationWrapperBuilderFactory;
import org.chromium.chrome.browser.notifications.channels.ChromeChannelDefinitions;
import org.chromium.components.browser_ui.notifications.NotificationMetadata;
import org.chromium.components.browser_ui.notifications.PendingIntentProvider;

@NullMarked
public final class WebViewAutoFetchNotifier {
    private static final String TAG = "AutoFetchNotifier";
    private static final String GROUP = "OfflinePageAutoFetchNotification";
    private static final String PROGRESS_TAG = "OfflinePageAutoFetchInProgressNotification:";
    private static final String EXTRA_PROFILE = "profile";

    private WebViewAutoFetchNotifier() {}

    public static final class CancelReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String token = intent.getStringExtra(EXTRA_PROFILE);
            if (token == null) return;
            var result = goAsync();
            OfflinePageRequestQueue.getInstance().cancelAutoFetch(token, result::finish);
        }
    }

    static void updateProgress(Context context, String token, int count) {
        try {
            var manager = context.getSystemService(NotificationManager.class);
            if (manager == null) return;
            String tag = PROGRESS_TAG + token;
            if (count == 0) {
                manager.cancel(tag, 0);
                return;
            }
            if (!manager.areNotificationsEnabled()) return;
            var metadata =
                    new NotificationMetadata(
                            NotificationUmaTracker.SystemNotificationType.OFFLINE_PAGES, tag, 0);
            var intent = new Intent(context, CancelReceiver.class)
                    .setIdentifier(tag)
                    .putExtra(EXTRA_PROFILE, token);
            var cancel = PendingIntentProvider.getBroadcast(
                    context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT);
            String title = context.getResources().getQuantityString(
                    R.plurals.offline_pages_auto_fetch_in_progress_notification_text, count);
            var notification =
                    NotificationWrapperBuilderFactory.createNotificationWrapperBuilder(
                                    ChromeChannelDefinitions.ChannelId.DOWNLOADS, metadata)
                            .setContentTitle(title)
                            .setGroup(GROUP)
                            .setSmallIcon(R.drawable.ic_chrome)
                            .setOnlyAlertOnce(true)
                            .addAction(
                                    0,
                                    context.getString(R.string.cancel),
                                    cancel,
                                    NotificationUmaTracker.ActionType.AUTO_FETCH_CANCEL)
                            .setDeleteIntent(cancel)
                            .build();
            if (notification == null) return;
            manager.notify(tag, 0, notification);
            NotificationUmaTracker.getInstance()
                    .onNotificationShown(
                            NotificationUmaTracker.SystemNotificationType.OFFLINE_PAGES, notification);
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not update the offline fetch notification", failure);
        }
    }

    static @Nullable Notification buildCompletion(
            Context context,
            String tag,
            int id,
            @Nullable String pageTitle,
            @Nullable String fileName,
            PendingIntent openArchive) {
        var metadata =
                new NotificationMetadata(
                        NotificationUmaTracker.SystemNotificationType.OFFLINE_PAGES, tag, id);
        String title = pageTitle;
        if (title == null || title.isEmpty()) {
            title = fileName == null ? "" : fileName.replaceFirst("(?i)\\.mht(?:ml)?$", "");
        }
        return NotificationWrapperBuilderFactory.createNotificationWrapperBuilder(
                        ChromeChannelDefinitions.ChannelId.DOWNLOADS, metadata)
                .setAutoCancel(true)
                .setContentIntent(openArchive)
                .setContentTitle(title)
                .setContentText(context.getString(R.string.offline_pages_auto_fetch_ready_notification_text))
                .setGroup(GROUP)
                .setSmallIcon(R.drawable.ic_chrome)
                .setOnlyAlertOnce(true)
                .build();
    }
}

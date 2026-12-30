package org.chromium.chrome.browser.download.items;

import android.net.Uri;

import org.chromium.base.Callback;
import org.chromium.base.ContextUtils;
import org.chromium.base.ResettersForTesting;
import org.chromium.base.ThreadUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.download.DownloadManagerBridge.DownloadEnqueueResponse;
import org.chromium.components.offline_items_collection.OfflineContentProvider;
import org.chromium.components.offline_items_collection.ContentId;
import org.chromium.components.offline_items_collection.OfflineItem;

import java.io.File;

@NullMarked
public class OfflineContentAggregatorFactory {
    public static final int ARCHIVE_NOTIFICATION_ID = 0;
    private static @Nullable OfflineContentProvider sProvider;

    public record DownloadDestination(
            File directory, String fileName, @Nullable OfflineItem existingItem, boolean reserved) {}

    private OfflineContentAggregatorFactory() {}

    public static void setOfflineContentProviderForTests(@Nullable OfflineContentProvider provider) {
        var oldValue = sProvider;
        sProvider = provider;
        ResettersForTesting.register(() -> sProvider = oldValue);
    }

    public static boolean usesPlatformDownloads() {
        return true;
    }

    public static boolean isAppManagedNetworkDownload(ContentId id) {
        return NetworkDownloadStore.NAMESPACE.equals(id.namespace);
    }

    public static boolean enqueueNetworkDownload(DownloadDestination destination, String url,
            String userAgent, @Nullable String mimeType, long total, @Nullable String cookies,
            @Nullable String otrProfileId,
            java.io.@Nullable InputStream response) {
        return get() instanceof PlatformDownloadProvider provider
                && provider.enqueueNetworkDownload(destination, url, userAgent, mimeType, total,
                        cookies, otrProfileId, response);
    }

    public static void resumePendingNetworkDownloads() {
        if (get() instanceof PlatformDownloadProvider provider) provider.resumePendingNetworkDownloads();
    }

    public static boolean hasActiveBackgroundDownloads() {
        return get() instanceof PlatformDownloadProvider provider && provider.hasActiveBackgroundDownloads();
    }

    public static boolean hasRetryableBackgroundDownloads() {
        return get() instanceof PlatformDownloadProvider provider && provider.hasRetryableBackgroundDownloads();
    }

    public static void reserveDownloadDestination(
            File directory,
            String fileName,
            boolean keepBoth,
            Callback<@Nullable DownloadDestination> callback) {
        if (get() instanceof PlatformDownloadProvider provider) {
            provider.reserveDownloadDestination(directory, fileName, keepBoth, callback);
        } else {
            callback.onResult(null);
        }
    }

    public static void finishDownloadReservation(
            DownloadDestination destination, @Nullable DownloadEnqueueResponse result) {
        if (get() instanceof PlatformDownloadProvider provider) {
            provider.finishDownloadReservation(destination, result);
        }
    }

    public static void openPublishedArchive(Uri uri) {
        if (get() instanceof PlatformDownloadProvider provider) {
            provider.openPublishedArchive(uri);
        }
    }

    public static void getPublishedArchive(Uri uri, Callback<@Nullable OfflineItem> callback) {
        if (!PageArchiveStore.isArchiveUrl(uri.toString())
                || !(get() instanceof PlatformDownloadProvider provider)) {
            callback.onResult(null);
            return;
        }
        provider.getPublishedArchive(uri, callback);
    }

    public static OfflineContentProvider get() {
        ThreadUtils.checkUiThread();
        if (sProvider == null) {
            sProvider = new PlatformDownloadProvider(ContextUtils.getApplicationContext());
        }
        return sProvider;
    }
}

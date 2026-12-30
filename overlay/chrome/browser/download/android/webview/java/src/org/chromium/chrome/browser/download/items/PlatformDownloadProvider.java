package org.chromium.chrome.browser.download.items;

import static org.chromium.build.NullUtil.assumeNonNull;

import android.app.DownloadManager;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore.DownloadColumns;
import android.provider.MediaStore.MediaColumns;

import org.chromium.base.Callback;
import org.chromium.base.ContextUtils;
import org.chromium.base.Log;
import org.chromium.base.ObserverList;
import org.chromium.base.PathUtils;
import org.chromium.base.ThreadUtils;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.SequencedTaskRunner;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.download.DownloadDirectoryProvider;
import org.chromium.chrome.browser.download.DownloadManagerBridge.DownloadEnqueueResponse;
import org.chromium.chrome.browser.download.items.OfflineContentAggregatorFactory.DownloadDestination;
import org.chromium.chrome.browser.profiles.OtrProfileId;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.components.offline_items_collection.ContentId;
import org.chromium.components.offline_items_collection.FailState;
import org.chromium.components.offline_items_collection.LaunchLocation;
import org.chromium.components.offline_items_collection.OfflineContentProvider;
import org.chromium.components.offline_items_collection.OfflineItem;
import org.chromium.components.offline_items_collection.OfflineItemFilter;
import org.chromium.components.offline_items_collection.OfflineItemProgressUnit;
import org.chromium.components.offline_items_collection.OfflineItemShareInfo;
import org.chromium.components.offline_items_collection.OfflineItemState;
import org.chromium.components.offline_items_collection.OpenParams;
import org.chromium.components.offline_items_collection.PendingState;
import org.chromium.components.offline_items_collection.RenameResult;
import org.chromium.components.offline_items_collection.ShareCallback;
import org.chromium.components.offline_items_collection.UpdateDelta;
import org.chromium.components.offline_items_collection.VisualsCallback;
import org.chromium.ui.base.MimeTypeUtils;
import org.chromium.url.GURL;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

@NullMarked
final class PlatformDownloadProvider implements OfflineContentProvider {
    private static final String TAG = "PlatformDownloads";
    private static final String NAMESPACE = "ANDROID_DOWNLOAD_MANAGER";
    private static final String ARCHIVE_NAMESPACE = "ANDROID_WEB_ARCHIVES";
    private static final String PDF_NAMESPACE = "ANDROID_SAVED_PDFS";
    private static final String IMAGE_NAMESPACE = "ANDROID_SAVED_IMAGES";
    private static final String DOWNLOAD_COMPLETE_PERMISSION =
            "android.permission.SEND_DOWNLOAD_COMPLETED_INTENTS";
    private static final long PROGRESS_REFRESH_MS = 1000;
    private static final String FILE_NAME_KEY = "name_";
    private static final String DIRECTORY_KEY = "directory_";
    private static final String START_TIME_KEY = "start_";
    private static final int MAX_FILENAME_BYTES = 255;
    private static final int MAX_DUPLICATE_SUFFIX = 9999;

    private record Entry(
            ContentId contentId,
            String displayName,
            String path,
            String mimeType,
            @Nullable Uri publishedUri,
            @Nullable String sourceUrl,
            long size,
            long received,
            long createdTime,
            long completedTime,
            @OfflineItemState int state,
            @PendingState int pendingState,
            @FailState int failState,
            @Nullable String otrProfileId) {
        OfflineItem toOfflineItem() {
            var item = new OfflineItem();
            item.id = contentId();
            item.title = displayName;
            item.filePath = path;
            item.mimeType = mimeType;
            item.filter = isArchive() ? OfflineItemFilter.PAGE : filterForMimeType(mimeType);
            item.originalUrl = sourceUrl == null ? null : new GURL(sourceUrl);
            item.url = item.originalUrl;
            item.totalSizeBytes = size;
            item.receivedBytes = received;
            item.creationTimeMs = createdTime;
            item.completionTimeMs = completedTime;
            item.state = state;
            item.pendingState = pendingState;
            item.failState = failState;
            item.isOpenable = state == OfflineItemState.COMPLETE;
            item.canRename = publishedUri != null;
            boolean networkDownload = NetworkDownloadStore.NAMESPACE.equals(contentId.namespace);
            item.isExternallyManaged = !networkDownload && publishedUri == null;
            item.isResumable = networkDownload && state != OfflineItemState.COMPLETE;
            item.allowMetered = networkDownload;
            item.hasUserGesture = networkDownload;
            item.isOffTheRecord = otrProfileId != null;
            item.otrProfileId = otrProfileId;
            if (!item.isOpenable) {
                item.timeRemainingMs = -1;
                item.progress =
                        new OfflineItem.Progress(
                                received, size > 0 ? size : null, OfflineItemProgressUnit.BYTES);
            }
            return item;
        }

        boolean isActive() {
            return state == OfflineItemState.IN_PROGRESS || state == OfflineItemState.PENDING;
        }

        boolean isArchive() {
            return ARCHIVE_NAMESPACE.equals(contentId.namespace);
        }
    }

    private final Context mContext;
    private final @Nullable DownloadManager mManager;
    private final NetworkDownloadStore mNetworkDownloads;
    private final SharedPreferences mPublicDownloads;
    private final Handler mUiHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRefreshTransfers = () -> refresh(null);
    private final SequencedTaskRunner mTasks =
            PostTask.createSequencedTaskRunner(TaskTraits.USER_VISIBLE_MAY_BLOCK);
    private final ObserverList<Observer> mObservers = new ObserverList<>();
    private final Set<File> mReservedDownloadNames = new HashSet<>();
    private Map<ContentId, Entry> mEntries = new LinkedHashMap<>();
    private boolean mCatalogInitialized;
    private boolean mReceiverRegistered;
    private boolean mPublishedObserverRegistered;

    private final ContentObserver mPublishedObserver =
            new ContentObserver(mUiHandler) {
                @Override
                public void onChange(boolean selfChange) {
                    if (mPublishedObserverRegistered) refresh(null);
                }
            };

    private final BroadcastReceiver mDownloadReceiver =
            new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) {
                        refresh(null);
                    }
                }
            };

    PlatformDownloadProvider(Context context) {
        mContext = context.getApplicationContext();
        mManager = mContext.getSystemService(DownloadManager.class);
        mPublicDownloads =
                mContext.getSharedPreferences("vium_public_download_jobs", Context.MODE_PRIVATE);
        mNetworkDownloads = new NetworkDownloadStore(mContext, () -> refresh(null));
        ProfileManager.addObserver(new ProfileManager.Observer() {
            @Override public void onProfileAdded(Profile profile) {}

            @Override public void onProfileDestroyed(Profile profile) {
                String id = OtrProfileId.serialize(profile.getOtrProfileId());
                if (id != null) mNetworkDownloads.discardPrivateProfile(id);
            }
        });
    }

    boolean enqueueNetworkDownload(DownloadDestination destination, String url, String userAgent,
            @Nullable String mimeType, long total, @Nullable String cookies, @Nullable String otrProfileId,
            java.io.@Nullable InputStream response) {
        ThreadUtils.checkUiThread();
        boolean accepted = mNetworkDownloads.enqueue(destination.directory(), destination.fileName(),
                url, userAgent, mimeType, total, cookies, otrProfileId, response);
        finishDownloadReservation(destination, null);
        refresh(null);
        return accepted;
    }

    void resumePendingNetworkDownloads() {
        mNetworkDownloads.resumePendingDownloads();
    }

    boolean hasActiveBackgroundDownloads() {
        return mNetworkDownloads.hasActiveBackgroundDownloads();
    }

    boolean hasRetryableBackgroundDownloads() {
        return mNetworkDownloads.hasRetryableBackgroundDownloads();
    }

    private static Entry networkEntry(NetworkDownloadStore.Entry entry) {
        return new Entry(new ContentId(NetworkDownloadStore.NAMESPACE, entry.id()), entry.name(),
                entry.path(), entry.mime(), entry.publication(), entry.sourceUrl(), entry.size(),
                entry.received(), entry.created(), entry.completed(), entry.state(),
                PendingState.NOT_PENDING, entry.failure(), entry.otrProfileId());
    }

    private void addNetworkEntries(Map<ContentId, Entry> entries) {
        for (var download : mNetworkDownloads.entries()) {
            Entry entry = networkEntry(download);
            entries.put(entry.contentId(), entry);
        }
    }

    void reserveDownloadDestination(
            File directory,
            String fileName,
            boolean keepBoth,
            Callback<@Nullable DownloadDestination> callback) {
        ThreadUtils.checkUiThread();
        mTasks.execute(
                () -> {
                    var destination = reserveDestination(directory, fileName, keepBoth);
                    PostTask.postTask(TaskTraits.UI_DEFAULT, callback.bind(destination));
                });
    }

    private @Nullable DownloadDestination reserveDestination(
            File selectedDirectory, String fileName, boolean keepBoth) {
        if (fileName.isEmpty()
                || fileName.startsWith(".")
                || !fileName.equals(new File(fileName).getName())
                || fileName.indexOf('\\') >= 0
                || fileName.codePoints().anyMatch(Character::isISOControl)
                || fileName.getBytes(StandardCharsets.UTF_8).length > MAX_FILENAME_BYTES) {
            return null;
        }
        var entries = readEntries(new DownloadManager.Query(), false);
        if (entries == null) return null;
        addNetworkEntries(entries);
        try {
            var directories = downloadDirectories();
            var directory = selectedDirectory.getCanonicalFile();
            String primary = PathUtils.getDownloadsDirectory();
            if (!primary.isEmpty() && new File(primary).getCanonicalFile().equals(directory)) {
                directory = directories.get(0);
            }
            if (!directories.contains(directory)) return null;
            var occupied = new LinkedHashMap<String, Entry>();
            for (var entry : entries.values()) {
                var parent = new File(entry.path()).getParentFile();
                if (directory.equals(parent)
                        && (entry.isActive() || entry.state() == OfflineItemState.COMPLETE)) {
                    occupied.putIfAbsent(entry.displayName(), entry);
                }
            }
            if (!isDestinationOccupied(directory, occupied, fileName)) {
                mReservedDownloadNames.add(new File(directory, fileName));
                return new DownloadDestination(directory, fileName, null, true);
            }
            if (!keepBoth) {
                var existing = occupied.get(fileName);
                return new DownloadDestination(
                        directory, fileName, existing == null ? null : existing.toOfflineItem(), false);
            }
            for (int suffix = 1; suffix <= MAX_DUPLICATE_SUFFIX; suffix++) {
                String candidate = withDuplicateSuffix(fileName, suffix);
                if (!isDestinationOccupied(directory, occupied, candidate)) {
                    mReservedDownloadNames.add(new File(directory, candidate));
                    return new DownloadDestination(directory, candidate, null, true);
                }
            }
        } catch (IOException | SecurityException failure) {
            Log.w(TAG, "Could not resolve a public download destination", failure);
        }
        return null;
    }

    private boolean isDestinationOccupied(File directory, Map<String, Entry> occupied, String name) {
        var file = new File(directory, name);
        return mReservedDownloadNames.contains(file)
                || occupied.containsKey(name)
                || file.exists()
                || Files.isSymbolicLink(file.toPath());
    }

    private static String withDuplicateSuffix(String fileName, int suffix) {
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String extension = dot > 0 ? fileName.substring(dot) : "";
        String suffixText = " (" + suffix + ")";
        int budget = MAX_FILENAME_BYTES - suffixText.length();
        int extensionBytes = extension.getBytes(StandardCharsets.UTF_8).length;
        if (extensionBytes >= budget) {
            base = fileName;
            extension = "";
        } else {
            budget -= extensionBytes;
        }
        int end = base.length();
        while (base.substring(0, end).getBytes(StandardCharsets.UTF_8).length > budget) {
            end = base.offsetByCodePoints(end, -1);
        }
        return base.substring(0, end) + suffixText + extension;
    }

    void finishDownloadReservation(
            DownloadDestination destination, @Nullable DownloadEnqueueResponse result) {
        ThreadUtils.checkUiThread();
        mTasks.execute(
                () -> {
                    if (!mReservedDownloadNames.remove(
                                    new File(destination.directory(), destination.fileName()))
                            || result == null || !result.result) {
                        return;
                    }
                    mPublicDownloads.edit()
                            .putString(FILE_NAME_KEY + result.downloadId, destination.fileName())
                            .putString(DIRECTORY_KEY + result.downloadId,
                                    destination.directory().getAbsolutePath())
                            .putLong(START_TIME_KEY + result.downloadId, result.startTime)
                            .apply();
                });
        if (result != null && result.result && !mObservers.isEmpty()) refresh(null);
    }

    @Override
    public void getAllItems(Callback<ArrayList<OfflineItem>> callback) {
        ThreadUtils.checkUiThread();
        refresh(callback);
    }

    private void refresh(@Nullable Callback<ArrayList<OfflineItem>> callback) {
        mTasks.execute(
                () -> {
                    var entries = readAllEntries();
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> {
                                if (entries != null) publish(entries);
                                else scheduleProgressRefresh();
                                if (callback != null) {
                                    var items = new ArrayList<OfflineItem>(mEntries.size());
                                    for (var entry : mEntries.values()) {
                                        items.add(entry.toOfflineItem());
                                    }
                                    callback.onResult(items);
                                }
                            });
                });
    }

    @Override
    public void getItemById(ContentId id, Callback<OfflineItem> callback) {
        getNullableItemById(id, item -> callback.onResult(assumeNonNull(item)));
    }

    private void getNullableItemById(ContentId id, Callback<@Nullable OfflineItem> callback) {
        ThreadUtils.checkUiThread();
        mTasks.execute(
                () -> {
                    var entry = readEntry(id);
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> callback.onResult(entry == null ? null : entry.toOfflineItem()));
                });
    }

    @Override
    public void openItem(OpenParams params, ContentId id) {
        ThreadUtils.checkUiThread();
        withShareableFile(
                id,
                (entry, uri) -> {
                    if (entry == null || uri == null) return;
                    var viewIntent = new Intent(Intent.ACTION_VIEW);
                    viewIntent.setDataAndType(uri, entry.mimeType());
                    viewIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    if (entry.isArchive() && !params.openWithChooser) {
                        viewIntent.setPackage(mContext.getPackageName());
                    }
                    Intent intent =
                            params.openWithChooser ? Intent.createChooser(viewIntent, null) : viewIntent;
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        mContext.startActivity(intent);
                    } catch (ActivityNotFoundException | SecurityException failure) {
                        Log.w(TAG, "Could not open system download", failure);
                    }
                });
    }

    void openPublishedArchive(Uri uri) {
        if (!PageArchiveStore.isArchiveUrl(uri.toString())) return;
        openItem(
                new OpenParams(LaunchLocation.DOWNLOAD_HOME),
                new ContentId(ARCHIVE_NAMESPACE, Long.toString(ContentUris.parseId(uri))));
    }

    void getPublishedArchive(Uri uri, Callback<@Nullable OfflineItem> callback) {
        getNullableItemById(
                new ContentId(ARCHIVE_NAMESPACE, Long.toString(ContentUris.parseId(uri))),
                callback);
    }

    @Override
    public void getShareInfoForItem(ContentId id, ShareCallback callback) {
        ThreadUtils.checkUiThread();
        withShareableFile(
                id,
                (entry, uri) -> {
                    if (uri == null) {
                        callback.onShareInfoAvailable(id, null);
                    } else {
                        var info = new OfflineItemShareInfo();
                        info.uri = uri;
                        callback.onShareInfoAvailable(id, info);
                    }
                });
    }

    private void withShareableFile(
            ContentId id,
            BiConsumer<@Nullable Entry, @Nullable Uri> callback) {
        mTasks.execute(
                () -> {
                    var entry = readEntry(id);
                    Uri uri = getOpenUri(entry);
                    PostTask.postTask(TaskTraits.UI_DEFAULT, () -> callback.accept(entry, uri));
                });
    }

    private @Nullable Uri getOpenUri(@Nullable Entry entry) {
        if (entry == null || entry.state() != OfflineItemState.COMPLETE) return null;
        if (entry.publishedUri() != null) return entry.publishedUri();
        return readDownloadUri(entry.contentId());
    }

    private @Nullable Uri readDownloadUri(ContentId id) {
        if (mManager == null) return null;
        try {
            return mManager.getUriForDownloadedFile(Long.parseLong(assumeNonNull(id.id)));
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not resolve system download", failure);
            return null;
        }
    }

    @Override
    public void removeItem(ContentId id) {
        removeItem(id, false);
    }

    private void removeItem(ContentId id, boolean cancelTransfer) {
        ThreadUtils.checkUiThread();
        if (NetworkDownloadStore.NAMESPACE.equals(id.namespace)) {
            mTasks.execute(() -> mNetworkDownloads.remove(assumeNonNull(id.id), cancelTransfer));
            return;
        }
        mTasks.execute(
                () -> {
                    var entry = readEntry(id);
                    if (entry != null
                            && (!cancelTransfer || entry.state() != OfflineItemState.COMPLETE)) {
                        try {
                            if (entry.publishedUri() != null) {
                                Uri published = entry.publishedUri();
                                int removed =
                                        mContext.getContentResolver().delete(published, null, null);
                                if (removed == 1 && entry.isArchive()) {
                                    PostTask.postTask(
                                            TaskTraits.UI_DEFAULT,
                                            () -> cancelArchiveNotification(published));
                                }
                            } else if (mManager != null) {
                                mManager.remove(Long.parseLong(assumeNonNull(id.id)));
                            }
                        } catch (RuntimeException failure) {
                            Log.w(TAG, "Could not remove system download", failure);
                        }
                    }
                    var remaining = readAllEntries();
                    if (remaining != null) {
                        PostTask.postTask(TaskTraits.UI_DEFAULT, () -> publish(remaining));
                    }
                });
    }

    private void cancelArchiveNotification(Uri uri) {
        var manager = mContext.getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.cancel(uri.toString(), OfflineContentAggregatorFactory.ARCHIVE_NOTIFICATION_ID);
        }
    }

    @Override
    public void cancelDownload(ContentId id) {
        removeItem(id, true);
    }

    @Override
    public void pauseDownload(ContentId id) {
        if (NetworkDownloadStore.NAMESPACE.equals(id.namespace)) {
            mNetworkDownloads.pause(assumeNonNull(id.id));
        }
    }

    @Override
    public void resumeDownload(ContentId id) {
        if (NetworkDownloadStore.NAMESPACE.equals(id.namespace)) {
            mNetworkDownloads.resume(assumeNonNull(id.id));
        }
    }

    @Override
    public void validateDangerousDownload(ContentId id) {}

    @Override
    public void getVisualsForItem(ContentId id, VisualsCallback callback) {
        PostTask.postTask(TaskTraits.UI_DEFAULT, () -> callback.onVisualsAvailable(id, null));
    }

    @Override
    public void renameItem(ContentId id, String name, Callback<Integer> callback) {
        ThreadUtils.checkUiThread();
        mTasks.execute(
                () -> {
                    var entry = readEntry(id);
                    Uri uri = entry == null ? null : entry.publishedUri();
                    int result = NetworkDownloadStore.NAMESPACE.equals(id.namespace)
                            ? mNetworkDownloads.rename(assumeNonNull(id.id), name)
                            : entry == null || uri == null
                                    ? RenameResult.FAILURE_UNAVAILABLE
                                    : PublishedDownloadStore.rename(
                                            mContext, uri, entry.mimeType(), entry.displayName(), name);
                    var entries = result == RenameResult.SUCCESS ? readAllEntries() : null;
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> {
                                if (entries != null) publish(entries);
                                callback.onResult(result);
                            });
                });
    }

    @Override
    public void addObserver(Observer observer) {
        ThreadUtils.checkUiThread();
        boolean first = mObservers.isEmpty();
        mObservers.addObserver(observer);
        if (!mReceiverRegistered && mManager != null) {
            ContextUtils.registerExportedBroadcastReceiver(
                    mContext,
                    mDownloadReceiver,
                    new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                    DOWNLOAD_COMPLETE_PERMISSION);
            mReceiverRegistered = true;
        }
        if (!mPublishedObserverRegistered) {
            mContext.getContentResolver().registerContentObserver(
                    PublishedDownloadStore.COLLECTION, true, mPublishedObserver);
            mPublishedObserverRegistered = true;
        }
        if (first) refresh(null);
    }

    @Override
    public void removeObserver(Observer observer) {
        ThreadUtils.checkUiThread();
        mObservers.removeObserver(observer);
        if (!mObservers.isEmpty()) return;
        mUiHandler.removeCallbacks(mRefreshTransfers);
        if (mReceiverRegistered) {
            mContext.unregisterReceiver(mDownloadReceiver);
            mReceiverRegistered = false;
        }
        if (mPublishedObserverRegistered) {
            mContext.getContentResolver().unregisterContentObserver(mPublishedObserver);
            mPublishedObserverRegistered = false;
        }
    }

    private @Nullable Entry readEntry(ContentId id) {
        if (id.id == null) return null;
        if (NetworkDownloadStore.NAMESPACE.equals(id.namespace)) {
            var download = mNetworkDownloads.entry(id.id);
            return download == null ? null : networkEntry(download);
        }
        try {
            long downloadId = Long.parseLong(id.id);
            Map<ContentId, Entry> entries;
            if (ARCHIVE_NAMESPACE.equals(id.namespace)) {
                entries =
                        readPublishedEntries(
                                downloadId, ARCHIVE_NAMESPACE, PageArchiveStore.MIME_TYPE);
            } else if (PDF_NAMESPACE.equals(id.namespace)) {
                entries = readPublishedEntries(downloadId, PDF_NAMESPACE, MimeTypeUtils.PDF_MIME_TYPE);
            } else if (IMAGE_NAMESPACE.equals(id.namespace)) {
                entries = readPublishedEntries(downloadId, IMAGE_NAMESPACE, PngDownloadStore.MIME_TYPE);
            } else if (NAMESPACE.equals(id.namespace)) {
                entries = readEntries(new DownloadManager.Query().setFilterById(downloadId), false);
            } else {
                return null;
            }
            return entries == null ? null : entries.get(id);
        } catch (NumberFormatException failure) {
            return null;
        }
    }

    private @Nullable Map<ContentId, Entry> readEntries(
            DownloadManager.Query query, boolean updateTrackedDownloads) {
        var entries = new LinkedHashMap<ContentId, Entry>();
        if (mManager == null) return entries;
        try (Cursor cursor = mManager.query(query)) {
            if (cursor == null) return null;
            var directories = downloadDirectories();
            int idColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID);
            int localColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI);
            int sourceColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_URI);
            int mimeColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE);
            int sizeColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES);
            int bytesColumn =
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR);
            int statusColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS);
            int reasonColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON);
            int timeColumn =
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP);
            var seenIds = new HashSet<String>();
            while (cursor.moveToNext()) {
                String id = Long.toString(cursor.getLong(idColumn));
                seenIds.add(id);
                int status = cursor.getInt(statusColumn);
                var path = resolvePublicPath(cursor.getString(localColumn), id, directories);
                if (path == null) continue;
                @OfflineItemState int state =
                        switch (status) {
                            case DownloadManager.STATUS_SUCCESSFUL -> OfflineItemState.COMPLETE;
                            case DownloadManager.STATUS_PENDING, DownloadManager.STATUS_PAUSED ->
                                    OfflineItemState.PENDING;
                            case DownloadManager.STATUS_RUNNING -> OfflineItemState.IN_PROGRESS;
                            case DownloadManager.STATUS_FAILED -> OfflineItemState.FAILED;
                            default -> OfflineItemState.CANCELLED;
                        };
                if (state == OfflineItemState.CANCELLED) continue;
                int reason = cursor.getInt(reasonColumn);
                long timestamp = cursor.getLong(timeColumn);
                long creation = mPublicDownloads.getLong(START_TIME_KEY + id, timestamp);
                String mime = cursor.getString(mimeColumn);
                var entry =
                        new Entry(
                                new ContentId(NAMESPACE, id),
                                new File(path).getName(),
                                path,
                                mime == null ? "application/octet-stream" : mime,
                                null,
                                cursor.getString(sourceColumn),
                                Math.max(0, cursor.getLong(sizeColumn)),
                                Math.max(0, cursor.getLong(bytesColumn)),
                                creation,
                                state == OfflineItemState.COMPLETE ? timestamp : 0,
                                state,
                                pendingState(status, reason),
                                state == OfflineItemState.FAILED
                                        ? failureState(reason)
                                        : FailState.NO_FAILURE,
                                null);
                entries.put(entry.contentId(), entry);
            }
            if (updateTrackedDownloads) removeMissingTrackedDownloads(seenIds);
            return entries;
        } catch (IOException | RuntimeException failure) {
            Log.w(TAG, "Could not query system downloads", failure);
            return null;
        }
    }

    private static List<File> downloadDirectories() throws IOException {
        var directories = new ArrayList<File>();
        directories.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                .getCanonicalFile());
        var secondary = DownloadDirectoryProvider.getSecondaryStorageDownloadDirectories();
        var secondaryDirectories = secondary.directories == null
                ? secondary.directoriesPreR : secondary.directories;
        for (File directory : secondaryDirectories) directories.add(directory.getCanonicalFile());
        return directories;
    }

    private @Nullable String resolvePublicPath(@Nullable String local, String id, List<File> directories)
            throws IOException {
        var uri = local == null ? null : Uri.parse(local);
        String path;
        if (uri != null && "file".equals(uri.getScheme())) {
            path = uri.getPath();
            if (path == null) return null;
        } else {
            String tracked = mPublicDownloads.getString(FILE_NAME_KEY + id, null);
            if (tracked == null || tracked.isEmpty() || !tracked.equals(new File(tracked).getName())) {
                return null;
            }
            String trackedDirectory = mPublicDownloads.getString(
                    DIRECTORY_KEY + id, directories.get(0).getAbsolutePath());
            if (trackedDirectory == null) return null;
            path = new File(trackedDirectory, tracked).getPath();
        }
        String canonical = new File(path).getCanonicalPath();
        for (File directory : directories) {
            if (canonical.startsWith(directory.getPath() + File.separator)) return canonical;
        }
        return null;
    }

    private void removeMissingTrackedDownloads(Set<String> ids) {
        var editor = mPublicDownloads.edit();
        boolean removed = false;
        for (String key : mPublicDownloads.getAll().keySet()) {
            if (!key.startsWith(FILE_NAME_KEY)) continue;
            String id = key.substring(FILE_NAME_KEY.length());
            if (ids.contains(id)) continue;
            editor.remove(key).remove(START_TIME_KEY + id).remove(DIRECTORY_KEY + id);
            removed = true;
        }
        if (removed) editor.apply();
    }

    private static @PendingState int pendingState(int status, int reason) {
        if (status == DownloadManager.STATUS_PENDING) return PendingState.PENDING_ANOTHER_DOWNLOAD;
        if (status != DownloadManager.STATUS_PAUSED) return PendingState.NOT_PENDING;
        return switch (reason) {
            case DownloadManager.PAUSED_WAITING_TO_RETRY,
                    DownloadManager.PAUSED_WAITING_FOR_NETWORK,
                    DownloadManager.PAUSED_QUEUED_FOR_WIFI -> PendingState.PENDING_NETWORK;
            default -> PendingState.PENDING_ANOTHER_DOWNLOAD;
        };
    }

    private static @FailState int failureState(int reason) {
        return switch (reason) {
            case DownloadManager.ERROR_INSUFFICIENT_SPACE -> FailState.FILE_NO_SPACE;
            case DownloadManager.ERROR_FILE_ERROR, DownloadManager.ERROR_FILE_ALREADY_EXISTS ->
                    FailState.FILE_FAILED;
            case DownloadManager.ERROR_DEVICE_NOT_FOUND -> FailState.FILE_ACCESS_DENIED;
            case DownloadManager.ERROR_HTTP_DATA_ERROR, DownloadManager.ERROR_CANNOT_RESUME ->
                    FailState.NETWORK_FAILED;
            case DownloadManager.ERROR_UNHANDLED_HTTP_CODE, DownloadManager.ERROR_TOO_MANY_REDIRECTS ->
                    FailState.SERVER_FAILED;
            case 401 -> FailState.SERVER_UNAUTHORIZED;
            case 403 -> FailState.SERVER_FORBIDDEN;
            case 404 -> FailState.SERVER_BAD_CONTENT;
            default -> FailState.CANNOT_DOWNLOAD;
        };
    }

    private @Nullable Map<ContentId, Entry> readAllEntries() {
        var downloads = readEntries(new DownloadManager.Query(), true);
        var archives = readPublishedEntries(null, ARCHIVE_NAMESPACE, PageArchiveStore.MIME_TYPE);
        var pdfs = readPublishedEntries(null, PDF_NAMESPACE, MimeTypeUtils.PDF_MIME_TYPE);
        var images = readPublishedEntries(null, IMAGE_NAMESPACE, PngDownloadStore.MIME_TYPE);
        if (downloads == null || archives == null || pdfs == null || images == null) return null;
        downloads.putAll(archives);
        downloads.putAll(pdfs);
        downloads.putAll(images);
        addNetworkEntries(downloads);
        return downloads;
    }

    private @Nullable Map<ContentId, Entry> readPublishedEntries(
            @Nullable Long publishedId, String namespace, String mimeType) {
        var entries = new LinkedHashMap<ContentId, Entry>();
        Uri query = publishedId == null
                ? PublishedDownloadStore.COLLECTION
                : ContentUris.withAppendedId(PublishedDownloadStore.COLLECTION, publishedId);
        String[] columns = {
            MediaColumns._ID,
            MediaColumns.DISPLAY_NAME,
            DownloadColumns.DOWNLOAD_URI,
            MediaColumns.SIZE,
            MediaColumns.DATE_ADDED
        };
        try (var cursor = PublishedDownloadStore.query(mContext, query, columns, mimeType)) {
            if (cursor == null) return null;
            while (cursor.moveToNext()) {
                long id = cursor.getLong(0);
                String name = cursor.getString(1);
                if (name == null
                        || (ARCHIVE_NAMESPACE.equals(namespace)
                                && !PageArchiveStore.isArchiveName(name))) {
                    continue;
                }
                Uri uri = ContentUris.withAppendedId(PublishedDownloadStore.COLLECTION, id);
                var entry = new Entry(
                        new ContentId(namespace, Long.toString(id)),
                        name,
                        uri.toString(),
                        mimeType,
                        uri,
                        cursor.getString(2),
                        cursor.getLong(3),
                                cursor.getLong(3),
                                cursor.getLong(4) * 1000,
                                cursor.getLong(4) * 1000,
                                OfflineItemState.COMPLETE,
                                PendingState.NOT_PENDING,
                                FailState.NO_FAILURE,
                                null);
                entries.put(entry.contentId(), entry);
            }
            return entries;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not query published downloads", failure);
            return null;
        }
    }

    private void publish(Map<ContentId, Entry> entries) {
        entries.values().removeIf(entry -> entry.otrProfileId() != null
                && !mNetworkDownloads.containsPrivateItem(assumeNonNull(entry.contentId().id)));
        var previous = mEntries;
        mEntries = entries;
        boolean initial = !mCatalogInitialized;
        mCatalogInitialized = true;
        for (var id : previous.keySet()) {
            if (entries.containsKey(id)) continue;
            for (var observer : mObservers) observer.onItemRemoved(id);
        }
        var added = new ArrayList<OfflineItem>();
        for (var entry : entries.values()) {
            var old = previous.get(entry.contentId());
            if (old == null) {
                if (!initial || entry.isActive()) added.add(entry.toOfflineItem());
            } else if (!entry.equals(old)) {
                var item = entry.toOfflineItem();
                var delta = new UpdateDelta();
                delta.stateChanged = old.state() != entry.state();
                for (var observer : mObservers) observer.onItemUpdated(item, delta);
            }
        }
        if (!added.isEmpty()) {
            for (var observer : mObservers) observer.onItemsAdded(added);
        }
        scheduleProgressRefresh();
    }

    private void scheduleProgressRefresh() {
        mUiHandler.removeCallbacks(mRefreshTransfers);
        if (mObservers.isEmpty()) return;
        for (var entry : mEntries.values()) {
            if (entry.isActive()) {
                mUiHandler.postDelayed(mRefreshTransfers, PROGRESS_REFRESH_MS);
                return;
            }
        }
    }

    private static @OfflineItemFilter int filterForMimeType(String mimeType) {
        if (mimeType.startsWith("image/")) return OfflineItemFilter.IMAGE;
        if (mimeType.startsWith("audio/")) return OfflineItemFilter.AUDIO;
        if (mimeType.startsWith("video/")) return OfflineItemFilter.VIDEO;
        if (mimeType.startsWith("text/") || MimeTypeUtils.PDF_MIME_TYPE.equals(mimeType)) {
            return OfflineItemFilter.DOCUMENT;
        }
        return OfflineItemFilter.OTHER;
    }
}

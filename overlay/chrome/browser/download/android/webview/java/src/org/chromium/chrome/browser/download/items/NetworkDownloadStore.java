package org.chromium.chrome.browser.download.items;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.FileUtils;
import android.os.storage.StorageManager;
import android.provider.MediaStore;

import org.chromium.base.Log;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.components.offline_items_collection.FailState;
import org.chromium.components.offline_items_collection.OfflineItemState;
import org.chromium.components.offline_items_collection.RenameResult;
import org.chromium.net.ChromiumNetworkAdapter;
import org.chromium.net.NetworkTrafficAnnotationTag;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.zip.GZIPInputStream;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.CookieHandler;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

@NullMarked
final class NetworkDownloadStore {
    static final String NAMESPACE = "VIUM_NETWORK_DOWNLOAD";
    private static final String TAG = "ViumDownloads";
    private static final Pattern RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    private static final int TIMEOUT_MS = 15000;
    private static final int MAX_REDIRECTS = 10;
    private static final int MAX_AUTOMATIC_RETRIES = 3;
    private static final String PRIVATE_PUBLICATION_PREFIX = "private:";
    private static final NetworkTrafficAnnotationTag TRAFFIC_ANNOTATION =
            NetworkTrafficAnnotationTag.createComplete("vium_user_download", """
                    semantics {
                      sender: "Browser downloads"
                      description: "Transfers a file that the user chose to download from a website."
                      trigger: "The browser receives or the user requests a GET file download."
                      data: "The requested URL, user agent, optional same-origin cookies and resume headers."
                      destination: WEBSITE
                    }
                    policy {
                      cookies_allowed: YES
                      cookies_store: "Android System WebView profile"
                      setting: "The user chooses whether to download a file."
                      policy_exception_justification: "The application enforces download restrictions before starting the request."
                    }
                    """);

    record Entry(String id, String name, String path, String mime, @Nullable String sourceUrl,
            @Nullable Uri publication, long created, long completed, long received, long size,
            @OfflineItemState int state, @FailState int failure, @Nullable String otrProfileId) {}

    private final Context mContext;
    private final SharedPreferences mCompleted;
    private final SharedPreferences mActive;
    private final SharedPreferences mPendingPublications;
    private final File mStaging;
    private final Runnable mChanged;
    private final ExecutorService mWorkers = Executors.newFixedThreadPool(3);
    private final ConcurrentHashMap<String, Transfer> mTransfers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> mPrivateCompleted = new ConcurrentHashMap<>();
    private volatile boolean mRestoring = true;
    private volatile boolean mResumeRequested;

    NetworkDownloadStore(Context context, Runnable changed) {
        mContext = context.getApplicationContext();
        mChanged = changed;
        mCompleted = mContext.getSharedPreferences("vium_network_downloads", Context.MODE_PRIVATE);
        mActive = mContext.getSharedPreferences("vium_active_network_downloads", Context.MODE_PRIVATE);
        mPendingPublications = mContext.getSharedPreferences("vium_pending_network_publications", Context.MODE_PRIVATE);
        mStaging = new File(mContext.getFilesDir(), "vium_network_downloads");
        mWorkers.execute(this::restore);
    }

    private void restore() {
        for (var entry : mCompleted.getAll().entrySet()) {
            try {
                if (!(entry.getValue() instanceof String value) || new JSONObject(value).isNull("url")) {
                    mCompleted.edit().remove(entry.getKey()).apply();
                }
            } catch (JSONException invalid) {
                mCompleted.edit().remove(entry.getKey()).apply();
            }
        }
        for (var entry : mPendingPublications.getAll().entrySet()) {
            if (!mCompleted.contains(entry.getKey()) && entry.getValue() instanceof String stored) {
                boolean privatePublication = stored.startsWith(PRIVATE_PUBLICATION_PREFIX);
                Uri uri = Uri.parse(privatePublication ? stored.substring(PRIVATE_PUBLICATION_PREFIX.length()) : stored);
                try {
                    if (!privatePublication || isPending(uri)) mContext.getContentResolver().delete(uri, null, null);
                } catch (RuntimeException failure) {
                    continue;
                }
            }
            mPendingPublications.edit().remove(entry.getKey()).apply();
        }
        var pending = new ArrayList<Transfer>();
        for (var item : mActive.getAll().entrySet()) {
            String id = item.getKey();
            if (mCompleted.contains(id) || !(item.getValue() instanceof String serialized)) {
                mActive.edit().remove(id).apply();
                continue;
            }
            try {
                if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("id");
                var record = new JSONObject(serialized);
                String name = record.getString("name");
                if (name.isEmpty() || !name.equals(new File(name).getName())) throw new JSONException("filename");
                var transfer = new Transfer(id, new File(record.getString("directory")), name,
                        record.getString("url"), record.getString("agent"), record.getString("mime"),
                        record.getLong("size"), null, null, record.getLong("created"));
                transfer.mValidator = record.isNull("etag") ? null : record.getString("etag");
                transfer.mResponseUrl = record.isNull("response") ? null : record.getString("response");
                transfer.mReceived = transfer.mFile.isFile() ? transfer.mFile.length() : 0;
                transfer.mState = record.getInt("state");
                transfer.mFailure = record.getInt("failure");
                transfer.mRetryableFailure = record.optBoolean("retryable");
                transfer.mAutomaticRetries = record.optInt("retries");
                if (transfer.mState == OfflineItemState.IN_PROGRESS) transfer.mState = OfflineItemState.PENDING;
                if (transfer.mState == OfflineItemState.COMPLETE || transfer.mState == OfflineItemState.CANCELLED) {
                    mActive.edit().remove(id).apply();
                    continue;
                }
                if (mTransfers.putIfAbsent(id, transfer) == null && transfer.mState == OfflineItemState.PENDING) {
                    pending.add(transfer);
                }
            } catch (JSONException | RuntimeException failure) {
                mActive.edit().remove(id).apply();
            }
        }
        File[] remnants = mStaging.listFiles();
        if (remnants != null) {
            for (File file : remnants) {
                if (file.getName().endsWith(".part") && !mTransfers.containsKey(file.getName().replace(".part", ""))) {
                    file.delete();
                }
            }
        }
        mRestoring = false;
        for (var transfer : pending) transfer.resumeAutomatically();
        if (mResumeRequested) resumePendingDownloads();
        changed();
    }

    private boolean isPending(Uri uri) {
        try (var cursor = mContext.getContentResolver().query(uri,
                new String[] {MediaStore.MediaColumns.IS_PENDING}, null, null, null)) {
            return cursor == null || !cursor.moveToFirst() || cursor.getInt(0) != 0;
        }
    }

    void discardPrivateProfile(String otrProfileId) {
        for (var transfer : mTransfers.values()) {
            if (otrProfileId.equals(transfer.mOtrProfileId)) transfer.cancel();
        }
        for (var item : mPrivateCompleted.entrySet()) {
            try {
                if (otrProfileId.equals(new JSONObject(item.getValue()).getString("otr"))) {
                    mPrivateCompleted.remove(item.getKey(), item.getValue());
                }
            } catch (JSONException invalid) {
                mPrivateCompleted.remove(item.getKey(), item.getValue());
            }
        }
        changed();
    }

    boolean containsPrivateItem(String id) {
        return mTransfers.containsKey(id) || mPrivateCompleted.containsKey(id);
    }

    void resumePendingDownloads() {
        if (mRestoring) {
            mResumeRequested = true;
            if (mRestoring) return;
        }
        mResumeRequested = false;
        for (var transfer : mTransfers.values()) transfer.resumeAutomatically();
    }

    boolean hasActiveBackgroundDownloads() {
        if (mRestoring) return true;
        for (var transfer : mTransfers.values()) {
            if (transfer.isActiveBackgroundDownload()) return true;
        }
        return false;
    }

    boolean hasRetryableBackgroundDownloads() {
        for (var transfer : mTransfers.values()) {
            if (transfer.canAutomaticallyRetry()) return true;
        }
        return false;
    }

    boolean enqueue(File directory, String name, String url, String userAgent,
            @Nullable String mimeType, long size, @Nullable String cookies, @Nullable String otrProfileId) {
        return enqueue(directory, name, url, userAgent, mimeType, size, cookies, otrProfileId, null);
    }

    boolean enqueue(File directory, String name, String url, String userAgent,
            @Nullable String mimeType, long size, @Nullable String cookies, @Nullable String otrProfileId,
            java.io.@Nullable InputStream response) {
        String id = UUID.randomUUID().toString();
        var transfer = new Transfer(id, directory, name, url, userAgent,
                mimeType == null || mimeType.isBlank() ? "application/octet-stream" : mimeType,
                size, cookies, otrProfileId, System.currentTimeMillis());
        if (response != null) {
            transfer.mResponse = response;
            transfer.mPersistent = false;
        }
        mTransfers.put(id, transfer);
        transfer.resume();
        changed();
        return true;
    }

    List<Entry> entries() {
        var entries = new ArrayList<Entry>();
        for (var transfer : mTransfers.values()) entries.add(transfer.snapshot());
        var completedIds = new java.util.HashSet<>(mCompleted.getAll().keySet());
        completedIds.addAll(mPrivateCompleted.keySet());
        for (var id : completedIds) {
            if (mTransfers.containsKey(id)) continue;
            var entry = completedEntry(id);
            if (entry != null) entries.add(entry);
        }
        return entries;
    }

    @Nullable Entry entry(String id) {
        var transfer = mTransfers.get(id);
        return transfer == null ? completedEntry(id) : transfer.snapshot();
    }

    private @Nullable Entry completedEntry(String id) {
        String value = mPrivateCompleted.get(id);
        if (value == null) value = mCompleted.getString(id, null);
        if (value == null) return null;
        try {
            var record = new JSONObject(value);
            var uri = Uri.parse(record.getString("uri"));
            String[] columns = {MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.MIME_TYPE};
            try (var cursor = mContext.getContentResolver().query(uri, columns, null, null, null)) {
                if (cursor == null || !cursor.moveToFirst()) return null;
                String name = cursor.getString(0);
                String mime = cursor.getString(2);
                if (name == null || mime == null) return null;
                long size = cursor.getLong(1);
                return new Entry(id, name, new File(record.getString("directory"), name).getAbsolutePath(),
                        mime, record.isNull("url") ? null : record.getString("url"), uri,
                        record.getLong("created"), record.getLong("completed"), size, size,
                        OfflineItemState.COMPLETE, FailState.NO_FAILURE, record.isNull("otr") ? null : record.getString("otr"));
            }
        } catch (JSONException | RuntimeException failure) {
            Log.w(TAG, "Could not read downloaded file metadata", failure.getClass().getSimpleName());
            return null;
        }
    }

    void pause(String id) {
        var transfer = mTransfers.get(id);
        if (transfer != null) transfer.pause();
    }

    void resume(String id) {
        var transfer = mTransfers.get(id);
        if (transfer != null) transfer.resume();
    }

    void remove(String id, boolean cancelOnly) {
        var transfer = mTransfers.get(id);
        if (transfer != null) {
            transfer.cancel();
            return;
        }
        if (cancelOnly) return;
        var entry = completedEntry(id);
        if (entry != null && entry.publication() != null) {
            try {
                if (mContext.getContentResolver().delete(entry.publication(), null, null) != 1) return;
            } catch (RuntimeException failure) {
                return;
            }
        }
        mCompleted.edit().remove(id).apply();
        mPrivateCompleted.remove(id);
        changed();
    }

    int rename(String id, String name) {
        var entry = completedEntry(id);
        if (entry == null || entry.publication() == null) return RenameResult.FAILURE_UNAVAILABLE;
        var file = new File(entry.path());
        File directory = file.getParentFile();
        if (directory == null || name.isEmpty() || name.startsWith(".") || !name.equals(new File(name).getName())
                || name.contains("\\") || name.codePoints().anyMatch(Character::isISOControl)) {
            return RenameResult.FAILURE_NAME_INVALID;
        }
        if (!name.equals(file.getName()) && new File(directory, name).exists()) return RenameResult.FAILURE_NAME_CONFLICT;
        try {
            var values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            if (mContext.getContentResolver().update(entry.publication(), values, null, null) != 1) {
                return RenameResult.FAILURE_UNAVAILABLE;
            }
            changed();
            return RenameResult.SUCCESS;
        } catch (RuntimeException failure) {
            return RenameResult.FAILURE_UNKNOWN;
        }
    }

    private void changed() {
        PostTask.postTask(TaskTraits.UI_DEFAULT, mChanged);
    }

    private final class Transfer {
        private final String mId;
        private final File mDirectory;
        private final String mName;
        private final String mUrl;
        private final String mUserAgent;
        private final String mMime;
        private final File mFile;
        private final long mCreated;
        private final @Nullable String mOtrProfileId;
        private boolean mPersistent;
        private java.io.@Nullable InputStream mResponse;
        private @Nullable String mCookies;
        private @Nullable String mValidator;
        private @Nullable String mResponseUrl;
        private @Nullable HttpURLConnection mConnection;
        private long mReceived;
        private long mSize;
        private int mState = OfflineItemState.PENDING;
        private int mFailure = FailState.NO_FAILURE;
        private boolean mRetryableFailure;
        private int mAutomaticRetries;
        private int mGeneration;
        private boolean mRunning;

        Transfer(String id, File directory, String name, String url, String userAgent, String mime,
                long size, @Nullable String cookies, @Nullable String otrProfileId, long created) {
            mId = id;
            mDirectory = directory;
            mName = name;
            mUrl = url;
            mUserAgent = userAgent;
            mMime = mime;
            mSize = size;
            mCookies = cookies;
            mOtrProfileId = otrProfileId;
            mCreated = created;
            mPersistent = otrProfileId == null && (cookies == null || cookies.isEmpty());
            mFile = new File(mStaging, id + ".part");
        }

        synchronized Entry snapshot() {
            return new Entry(mId, mName, new File(mDirectory, mName).getAbsolutePath(), mMime,
                    mOtrProfileId == null ? mUrl : null, null, mCreated, 0, mReceived, mSize,
                    mState, mFailure, mOtrProfileId);
        }

        synchronized void resume() {
            mAutomaticRetries = 0;
            start();
        }

        synchronized void resumeAutomatically() {
            if (!mPersistent || (mState != OfflineItemState.PENDING && !canAutomaticallyRetry())) return;
            if (mState == OfflineItemState.INTERRUPTED || mState == OfflineItemState.FAILED) mAutomaticRetries++;
            start();
        }

        synchronized boolean isActiveBackgroundDownload() {
            return mPersistent && (mState == OfflineItemState.IN_PROGRESS || mState == OfflineItemState.PENDING);
        }

        synchronized boolean canAutomaticallyRetry() {
            return mPersistent && (mState == OfflineItemState.INTERRUPTED || mState == OfflineItemState.FAILED) && mRetryableFailure
                    && mAutomaticRetries < MAX_AUTOMATIC_RETRIES;
        }

        private void start() {
            if (mState == OfflineItemState.CANCELLED || mState == OfflineItemState.COMPLETE
                    || mState == OfflineItemState.IN_PROGRESS) return;
            mState = OfflineItemState.IN_PROGRESS;
            mFailure = FailState.NO_FAILURE;
            mRetryableFailure = false;
            mGeneration++;
            persist();
            startIfIdle();
            changed();
        }

        synchronized void pause() {
            if (mState != OfflineItemState.IN_PROGRESS) return;
            mState = OfflineItemState.PAUSED;
            mGeneration++;
            persist();
            if (mConnection != null) mConnection.disconnect();
            changed();
        }

        synchronized void cancel() {
            mState = OfflineItemState.CANCELLED;
            mGeneration++;
            closeResponse();
            mCookies = null;
            if (mConnection != null) mConnection.disconnect();
            mTransfers.remove(mId, this);
            mActive.edit().remove(mId).apply();
            if (!mRunning) mFile.delete();
            changed();
        }

        private synchronized boolean current(int generation) {
            return mState == OfflineItemState.IN_PROGRESS && generation == mGeneration;
        }

        private void persist() {
            if (!mPersistent) return;
            try {
                var record = new JSONObject();
                record.put("directory", mDirectory.getAbsolutePath());
                record.put("name", mName);
                record.put("url", mUrl);
                record.put("agent", mUserAgent);
                record.put("mime", mMime);
                record.put("created", mCreated);
                record.put("size", mSize);
                record.put("etag", mValidator == null ? JSONObject.NULL : mValidator);
                record.put("response", mResponseUrl == null ? JSONObject.NULL : mResponseUrl);
                record.put("state", mState);
                record.put("failure", mFailure);
                record.put("retryable", mRetryableFailure);
                record.put("retries", mAutomaticRetries);
                mActive.edit().putString(mId, record.toString()).apply();
            } catch (JSONException failure) {
                Log.w(TAG, "Could not persist download metadata");
            }
        }

        private synchronized void startIfIdle() {
            if (mRunning || mState != OfflineItemState.IN_PROGRESS) return;
            int generation = mGeneration;
            mRunning = true;
            mWorkers.execute(() -> run(generation));
        }

        private void closeResponse() {
            if (mResponse == null) return;
            try { mResponse.close(); } catch (IOException ignored) {}
        }

        private void consumeResponse(java.io.InputStream input, int generation) throws IOException {
            try (var output = new java.io.RandomAccessFile(mFile, "rw")) {
                output.seek(mReceived);
                byte[] block = new byte[65536];
                while (current(generation)) {
                    int length = input.read(block);
                    if (length < 0) {
                        synchronized (this) {
                            if (mSize >= 0 && mReceived != mSize)
                                throw new TransferFailure(FailState.SERVER_BAD_CONTENT, false);
                            mSize = mReceived;
                        }
                        output.getFD().sync();
                        input.close();
                        return;
                    }
                    if (mSize >= 0 && mReceived + length > mSize)
                        throw new TransferFailure(FailState.SERVER_BAD_CONTENT, false);
                    output.write(block, 0, length);
                    synchronized (this) { mReceived += length; }
                }
            }
        }

        private void run(int generation) {
            try {
                if (!mStaging.isDirectory() && !mStaging.mkdirs()) throw new TransferFailure(FailState.FILE_FAILED, false);
                var response = mResponse;
                if (response != null) {
                    consumeResponse(response, generation);
                } else {
                    if (CookieHandler.getDefault() != null) throw new TransferFailure(FailState.CANNOT_DOWNLOAD, false);
                    transfer(generation);
                }
                if (current(generation)) {
                    try {
                        publish(generation);
                    } catch (IOException | RuntimeException publicationFailure) {
                        Log.w(TAG, "Publishing received file failed (%s)", publicationFailure.getClass().getSimpleName());
                        throw new TransferFailure(FailState.FILE_FAILED, false);
                    }
                }
            } catch (IOException | RuntimeException failure) {
                synchronized (this) {
                    if (current(generation)) {
                        mState = OfflineItemState.FAILED;
                        if (mResponse != null) Log.w(TAG, "Engine transfer failed at %d of %d bytes (%s)",
                                mReceived, mSize, failure.getClass().getSimpleName());
                        closeResponse();
                        if (failure instanceof TransferFailure transferFailure) {
                            mFailure = transferFailure.reason;
                            mRetryableFailure = transferFailure.retryable;
                        } else {
                            mFailure = FailState.NETWORK_FAILED;
                            mRetryableFailure = failure instanceof java.net.SocketException
                                    || failure instanceof java.net.SocketTimeoutException
                                    || failure instanceof java.net.UnknownHostException;
                        }
                        if (mRetryableFailure) mState = OfflineItemState.INTERRUPTED;
                        persist();
                    }
                }
            } finally {
                synchronized (this) {
                    if (mConnection != null) mConnection.disconnect();
                    mConnection = null;
                    mRunning = false;
                    if (mState == OfflineItemState.CANCELLED) mFile.delete();
                    if (mState == OfflineItemState.IN_PROGRESS && mGeneration != generation) startIfIdle();
                }
                changed();
            }
        }

        private static @Nullable String resumeValidator(HttpURLConnection connection) {
            String etag = connection.getHeaderField("ETag");
            if (etag != null) {
                return etag.length() >= 2 && etag.startsWith("\"") && etag.endsWith("\"") ? etag : null;
            }
            long modified = connection.getLastModified();
            if (modified <= 0 || connection.getDate() - modified < 60_000) return null;
            return connection.getHeaderField("Last-Modified");
        }

        private synchronized long resumedSize(HttpURLConnection connection, URL target,
                long offset, long length, @Nullable String validator) {
            if (offset <= 0 || validator == null || !validator.equals(mValidator)
                    || !target.toExternalForm().equals(mResponseUrl)) return -1;
            String range = connection.getHeaderField("Content-Range");
            if (range == null) return -1;
            var match = RANGE.matcher(range);
            if (!match.matches()) return -1;
            try {
                long start = Long.parseLong(match.group(1));
                long end = Long.parseLong(match.group(2));
                long size = Long.parseLong(match.group(3));
                if (start != offset || size <= start || end != size - 1
                        || (mSize >= 0 && size != mSize)
                        || (length >= 0 && length != size - start)) return -1;
                return size;
            } catch (NumberFormatException e) {
                return -1;
            }
        }

        private void transfer(int generation) throws IOException {
            long offset = mFile.isFile() ? mFile.length() : 0;
            String validator;
            synchronized (this) {
                if (!current(generation)) return;
                if (offset > 0 && mSize >= 0 && offset == mSize && mReceived == mSize) return;
                validator = mValidator;
                if (validator == null) offset = 0;
            }
            URL initial = new URL(mUrl);
            URL target = initial;
            for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
                if (!current(generation)) return;
                String protocol = target.getProtocol();
                if (!("https".equals(protocol) || "http".equals(protocol)) || target.getUserInfo() != null
                        || ("https".equals(initial.getProtocol()) && !"https".equals(protocol))) {
                    throw new TransferFailure(FailState.SERVER_FAILED, false);
                }
                var connection = (HttpURLConnection) ChromiumNetworkAdapter.openConnection(target, TRAFFIC_ANNOTATION);
                synchronized (this) {
                    if (!current(generation)) { connection.disconnect(); return; }
                    mConnection = connection;
                    connection.setRequestProperty("User-Agent", mUserAgent);
                    connection.setRequestProperty("Accept-Encoding", "identity");
                    if (mCookies != null && !mCookies.isEmpty() && target.toExternalForm().equals(initial.toExternalForm())) {
                        connection.setRequestProperty("Cookie", mCookies);
                    }
                }
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(TIMEOUT_MS);
                connection.setReadTimeout(TIMEOUT_MS);
                connection.setUseCaches(false);
                if (offset > 0 && validator != null) {
                    connection.setRequestProperty("Range", "bytes=" + offset + "-");
                    connection.setRequestProperty("If-Range", validator);
                }
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    connection.disconnect();
                    if (location == null || redirects == MAX_REDIRECTS) throw new TransferFailure(FailState.SERVER_FAILED, false);
                    target = new URL(target, location);
                    continue;
                }
                if (status == 416 && offset > 0) {
                    synchronized (this) { mValidator = null; persist(); }
                    connection.disconnect();
                    offset = 0;
                    validator = null;
                    target = initial;
                    continue;
                }
                if (status != 200 && status != 206) {
                    int reason = switch (status) {
                        case 401 -> FailState.SERVER_UNAUTHORIZED;
                        case 403 -> FailState.SERVER_FORBIDDEN;
                        case 404 -> FailState.SERVER_BAD_CONTENT;
                        default -> FailState.SERVER_FAILED;
                    };
                    throw new TransferFailure(reason, status == 408 || status == 429 || status >= 500);
                }
                long size = connection.getContentLengthLong();
                String encoding = connection.getContentEncoding();
                boolean gzip = "gzip".equalsIgnoreCase(encoding) || "x-gzip".equalsIgnoreCase(encoding);
                if (!gzip && encoding != null && !"identity".equalsIgnoreCase(encoding)) {
                    throw new TransferFailure(FailState.SERVER_BAD_CONTENT, false);
                }
                String responseValidator = gzip ? null : resumeValidator(connection);
                if (status == 206) {
                    if (offset == 0) throw new TransferFailure(FailState.SERVER_BAD_CONTENT, false);
                    size = resumedSize(connection, target, offset, size, responseValidator);
                    if (size < 0) {
                        synchronized (this) { mValidator = null; persist(); }
                        connection.disconnect();
                        offset = 0;
                        validator = null;
                        target = initial;
                        continue;
                    }
                } else {
                    offset = 0;
                    if (gzip) size = -1;
                }
                try (var output = new RandomAccessFile(mFile, "rw")) {
                    synchronized (this) {
                        if (!current(generation)) return;
                        output.setLength(offset);
                        output.seek(offset);
                        mValidator = responseValidator;
                        mResponseUrl = target.toExternalForm();
                        mSize = size;
                        mReceived = offset;
                        persist();
                    }
                    try (var raw = connection.getInputStream();
                            var input = gzip ? new GZIPInputStream(raw) : raw) {
                        byte[] buffer = new byte[64 * 1024];
                        while (current(generation)) {
                            int count = input.read(buffer);
                            if (count < 0) break;
                            if (size >= 0 && count > size - output.getFilePointer()) {
                                output.setLength(0);
                                throw new TransferFailure(FailState.SERVER_BAD_CONTENT, false);
                            }
                            try {
                                output.write(buffer, 0, count);
                            } catch (IOException fileFailure) {
                                throw new TransferFailure(FailState.FILE_FAILED, false);
                            }
                            synchronized (this) { mReceived += count; }
                        }
                    }
                    output.getFD().sync();
                }
                synchronized (this) {
                    if (current(generation) && mSize >= 0 && mReceived != mSize) {
                        throw new TransferFailure(FailState.SERVER_BAD_CONTENT, true);
                    }
                    if (current(generation) && mSize < 0) mSize = mReceived;
                }
                return;
            }
            if (current(generation)) throw new TransferFailure(FailState.SERVER_FAILED, false);
        }

        private void publish(int generation) throws IOException {
            var resolver = mContext.getContentResolver();
            Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            File root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).getCanonicalFile();
            String relative = Environment.DIRECTORY_DOWNLOADS + "/";
            File directory = mDirectory.getCanonicalFile();
            if (!directory.equals(root)) {
                if (Build.VERSION.SDK_INT < 30) throw new IOException("destination");
                var manager = mContext.getSystemService(StorageManager.class);
                var volume = manager == null ? null : manager.getStorageVolume(directory);
                if (volume == null || volume.getMediaStoreVolumeName() == null || volume.getDirectory() == null) {
                    throw new IOException("destination");
                }
                relative = volume.getDirectory().getCanonicalFile().toPath().relativize(directory.toPath()).toString() + "/";
                if (!relative.startsWith(Environment.DIRECTORY_DOWNLOADS + "/")) throw new IOException("destination");
                collection = MediaStore.Downloads.getContentUri(volume.getMediaStoreVolumeName());
            }
            var values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, mName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mMime);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, relative);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            if (mOtrProfileId == null) values.put(MediaStore.DownloadColumns.DOWNLOAD_URI, mUrl);
            Uri uri = resolver.insert(collection, values);
            if (uri == null) throw new IOException("publication");
            boolean completed = false;
            try {
                String pendingRecord = mOtrProfileId == null ? uri.toString() : PRIVATE_PUBLICATION_PREFIX + uri;
                if (!mPendingPublications.edit().putString(mId, pendingRecord).commit()) throw new IOException("publication metadata");
                try (var cursor = resolver.query(uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                    if (cursor == null || !cursor.moveToFirst() || !mName.equals(cursor.getString(0))) {
                        Log.w(TAG, "Reserved name differs from the MediaStore entry");
                        throw new IOException("filename conflict");
                    }
                }
                try (var input = new FileInputStream(mFile); var output = resolver.openOutputStream(uri, "w")) {
                    if (output == null || FileUtils.copy(input, output) != mFile.length()) throw new IOException("publication length");
                }
                synchronized (this) {
                    if (!current(generation)) return;
                    var record = new JSONObject();
                    try {
                        record.put("uri", uri.toString());
                        record.put("directory", directory.getAbsolutePath());
                        record.put("url", mOtrProfileId == null ? mUrl : JSONObject.NULL);
                        record.put("created", mCreated);
                        record.put("completed", System.currentTimeMillis());
                        record.put("otr", mOtrProfileId == null ? JSONObject.NULL : mOtrProfileId);
                    } catch (JSONException invalid) { throw new IOException("metadata", invalid); }
                    values.clear();
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    if (resolver.update(uri, values, null, null) != 1) throw new IOException("publication");
                    if (mOtrProfileId == null) {
                        if (!mCompleted.edit().putString(mId, record.toString()).commit()) throw new IOException("metadata");
                    } else {
                        mPrivateCompleted.put(mId, record.toString());
                    }
                    mActive.edit().remove(mId).apply();
                    completed = true;
                    mState = OfflineItemState.COMPLETE;
                    mCookies = null;
                    mTransfers.remove(mId, this);
                }
                mFile.delete();
            } finally {
                if (!completed) resolver.delete(uri, null, null);
                mPendingPublications.edit().remove(mId).apply();
            }
        }
    }

    private static final class TransferFailure extends IOException {
        private static final long serialVersionUID = 1L;
        final @FailState int reason;
        final boolean retryable;

        TransferFailure(@FailState int reason, boolean retryable) {
            this.reason = reason;
            this.retryable = retryable;
        }
    }
}

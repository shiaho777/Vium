package org.chromium.chrome.browser.tab_ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.AtomicFile;
import android.util.Base64;
import android.util.LruCache;
import android.util.Size;

import org.chromium.base.Callback;
import org.chromium.base.PathUtils;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.SequencedTaskRunner;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

@NullMarked
final class LocalTabThumbnailCache {
    private static final int PRIVATE_CACHE_BYTES = 16 * 1024 * 1024;
    private static final int JPEG_QUALITY = 97;
    private static @Nullable LocalTabThumbnailCache sInstance;

    record Key(int id, String url, boolean offTheRecord) {}

    private record PrivateThumbnail(String url, Bitmap bitmap) {}

    private record Read(Key key, Object token) {}

    private final Supplier<File> mDirectory;
    private final SequencedTaskRunner mDisk =
            PostTask.createSequencedTaskRunner(TaskTraits.USER_VISIBLE_MAY_BLOCK);
    private final Semaphore mWrites;
    private final ArrayList<Read> mReads = new ArrayList<>();
    private final LruCache<Integer, PrivateThumbnail> mPrivateThumbnails =
            new LruCache<>(PRIVATE_CACHE_BYTES) {
                @Override
                protected int sizeOf(Integer id, PrivateThumbnail thumbnail) {
                    return thumbnail.bitmap().getAllocationByteCount();
                }
            };

    static LocalTabThumbnailCache getInstance(int writeQueueSize) {
        if (sInstance == null) {
            sInstance =
                    new LocalTabThumbnailCache(
                            () -> new File(PathUtils.getThumbnailCacheDirectory(), "vium"),
                            writeQueueSize);
        }
        return sInstance;
    }

    LocalTabThumbnailCache(Supplier<File> directory, int writeQueueSize) {
        mDirectory = directory;
        mWrites = new Semaphore(writeQueueSize);
    }

    File getDirectory() {
        return mDirectory.get();
    }

    void put(Key key, Bitmap bitmap, Runnable onSaved) {
        if (key.offTheRecord()) {
            mPrivateThumbnails.put(key.id(), new PrivateThumbnail(key.url(), bitmap));
            onSaved.run();
            return;
        }
        if (!mWrites.tryAcquire()) return;

        mDisk.execute(
                () -> {
                    try {
                        if (save(key, bitmap)) {
                            PostTask.postTask(TaskTraits.UI_USER_VISIBLE, onSaved);
                        }
                    } finally {
                        mWrites.release();
                    }
                });
    }

    void get(Key key, Size size, boolean fullResolution, Callback<@Nullable Bitmap> callback) {
        int minimumSample = fullResolution ? 1 : 2;
        if (key.offTheRecord()) {
            var thumbnail = mPrivateThumbnails.get(key.id());
            callback.onResult(
                    thumbnail == null || !thumbnail.url().equals(key.url())
                            ? null
                            : scaleBitmap(thumbnail.bitmap(), size, minimumSample));
            return;
        }

        var read = new Read(key, new Object());
        mReads.add(read);
        mDisk.execute(
                () -> {
                    var file = fileFor(key);
                    Bitmap bitmap =
                            file.isFile() ? decodeJpeg(file.getPath(), size, minimumSample) : null;
                    PostTask.postTask(
                            TaskTraits.UI_USER_VISIBLE,
                            () -> callback.onResult(mReads.remove(read) ? bitmap : null));
                });
    }

    void invalidateIfChanged(int tabId, String url) {
        var thumbnail = mPrivateThumbnails.get(tabId);
        if (thumbnail != null && !thumbnail.url().equals(url)) mPrivateThumbnails.remove(tabId);
        mReads.removeIf(read -> read.key().id() == tabId && !read.key().url().equals(url));
        mDisk.execute(() -> removeFilesExcept(tabDirectory(tabId), jpegName(url)));
    }

    void remove(int tabId) {
        mPrivateThumbnails.remove(tabId);
        mReads.removeIf(read -> read.key().id() == tabId);
        mDisk.execute(() -> removeDirectory(tabDirectory(tabId)));
    }

    void keepOnly(int[] tabIds) {
        Set<Integer> retained = new HashSet<>();
        for (int tabId : tabIds) retained.add(tabId);
        for (int tabId : mPrivateThumbnails.snapshot().keySet()) {
            if (!retained.contains(tabId)) mPrivateThumbnails.remove(tabId);
        }
        mReads.removeIf(read -> !retained.contains(read.key().id()));
        mDisk.execute(
                () -> {
                    File[] dirs = getDirectory().listFiles();
                    if (dirs == null) return;
                    Set<String> retainedNames = new HashSet<>();
                    for (int tabId : retained) retainedNames.add(Integer.toString(tabId));
                    for (File dir : dirs) {
                        if (!retainedNames.contains(dir.getName())) removeDirectory(dir);
                    }
                });
    }

    private boolean save(Key key, Bitmap bitmap) {
        File dir = tabDirectory(key.id());
        if (!dir.isDirectory() && !dir.mkdirs()) return false;

        File destination = new File(dir, jpegName(key.url()));
        AtomicFile atomicFile = new AtomicFile(destination);
        FileOutputStream stream = null;
        try {
            stream = atomicFile.startWrite();
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, stream)) return false;
            atomicFile.finishWrite(stream);
            stream = null;
        } catch (IOException failure) {
            return false;
        } finally {
            if (stream != null) atomicFile.failWrite(stream);
        }
        if (!destination.isFile()) return false;
        removeFilesExcept(dir, destination.getName());
        return true;
    }

    private File fileFor(Key key) {
        return new File(tabDirectory(key.id()), jpegName(key.url()));
    }

    private File tabDirectory(int tabId) {
        return new File(getDirectory(), Integer.toString(tabId));
    }

    private static String jpegName(String url) {
        try {
            byte[] hash =
                    MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
            return Base64.encodeToString(hash, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING)
                    + ".jpeg";
        } catch (NoSuchAlgorithmException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void removeDirectory(File dir) {
        removeFilesExcept(dir, null);
        dir.delete();
    }

    private static void removeFilesExcept(File dir, @Nullable String retained) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (!file.getName().equals(retained)) file.delete();
        }
    }

    static @Nullable Bitmap decodeJpeg(String path, Size size) {
        return decodeJpeg(path, size, 1);
    }

    private static @Nullable Bitmap decodeJpeg(String path, Size size, int minimumSample) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        int sample = minimumSample;
        if (size.getWidth() > 0 && size.getHeight() > 0) {
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, options);
            sample = getSampleSize(options.outWidth, options.outHeight, size, minimumSample);
            options.inJustDecodeBounds = false;
        }
        options.inSampleSize = sample;
        return BitmapFactory.decodeFile(path, options);
    }

    private static Bitmap scaleBitmap(Bitmap bitmap, Size size, int minimumSample) {
        int scale = getSampleSize(bitmap.getWidth(), bitmap.getHeight(), size, minimumSample);
        if (scale == 1) return bitmap;
        return Bitmap.createScaledBitmap(
                bitmap,
                Math.max(1, bitmap.getWidth() / scale),
                Math.max(1, bitmap.getHeight() / scale),
                true);
    }

    private static int getSampleSize(int width, int height, Size size, int minimumSample) {
        int sample = minimumSample;
        if (size.getWidth() <= 0 || size.getHeight() <= 0) return sample;
        while (width / sample / 2 >= size.getWidth()
                && height / sample / 2 >= size.getHeight()) {
            sample *= 2;
        }
        return sample;
    }
}

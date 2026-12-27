package org.chromium.components.browser_ui.photo_picker;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SharedMemory;
import android.system.ErrnoException;
import android.system.OsConstants;

import org.chromium.base.Callback;
import org.chromium.base.ContextUtils;
import org.chromium.base.ThreadUtils;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public final class IsolatedImageDecoder {
    static final String KEY_IMAGE_BYTES = "compressed_image";
    static final String KEY_CONTACT_ICON = "contact_icon";
    static final String KEY_DESIRED_SIZE = "desired_size";

    private static final int MAX_WALLPAPER_BYTES = 25 * 1024 * 1024;
    private static final int MAX_CONTACT_BYTES = 1024 * 1024;
    private static final int MAX_CONTACT_DIMENSION = 1024;
    private static final int MAX_WALLPAPER_DIMENSION = 2556;

    private IsolatedImageDecoder() {}

    public static void decodeWallpaper(byte[] data, Callback<@Nullable Bitmap> callback) {
        decode(data, false, 0, callback);
    }

    public static void decodeContactIcon(
            byte[] data, int desiredSize, Callback<@Nullable Bitmap> callback) {
        decode(data, true, Math.max(0, Math.min(desiredSize, MAX_CONTACT_DIMENSION)), callback);
    }

    private static void decode(byte[] data, boolean contact, int desiredSize,
            Callback<@Nullable Bitmap> callback) {
        ThreadUtils.assertOnUiThread();
        if (data.length == 0 || data.length > (contact ? MAX_CONTACT_BYTES : MAX_WALLPAPER_BYTES)) {
            PostTask.postTask(TaskTraits.UI_DEFAULT, callback.bind(null));
            return;
        }
        PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
            SharedMemory memory = prepareMemory(data);
            PostTask.postTask(TaskTraits.UI_DEFAULT, () -> {
                if (memory == null) {
                    callback.onResult(null);
                    return;
                }
                Bundle request = new Bundle();
                request.putParcelable(KEY_IMAGE_BYTES, memory);
                request.putBoolean(KEY_CONTACT_ICON, contact);
                request.putInt(KEY_DESIRED_SIZE, desiredSize);
                new Request(memory, request, callback).start();
            });
        });
    }

    private static @Nullable SharedMemory prepareMemory(byte[] data) {
        SharedMemory memory = null;
        boolean succeeded = false;
        try {
            memory = SharedMemory.create("browser_image", data.length);
            var buffer = memory.mapReadWrite();
            try {
                buffer.put(data);
            } finally {
                SharedMemory.unmap(buffer);
            }
            succeeded = memory.setProtect(OsConstants.PROT_READ);
            return succeeded ? memory : null;
        } catch (ErrnoException | RuntimeException | OutOfMemoryError e) {
            return null;
        } finally {
            if (!succeeded && memory != null) memory.close();
        }
    }

    private static final class Request implements ServiceConnection {
        private final Context mContext = ContextUtils.getApplicationContext();
        private final Handler mHandler = new Handler(Looper.getMainLooper());
        private final Runnable mTimeout = () -> finish(null);
        private final SharedMemory mMemory;
        private final Bundle mRequest;
        private final Callback<@Nullable Bitmap> mCallback;
        private boolean mBound;
        private boolean mFinished;

        Request(SharedMemory memory, Bundle request, Callback<@Nullable Bitmap> callback) {
            mMemory = memory;
            mRequest = request;
            mCallback = callback;
        }

        void start() {
            Intent intent = new Intent(IDecoderService.class.getName());
            intent.setClassName(mContext.getPackageName(),
                    "org.chromium.chrome.browser.photo_picker.DecoderService");
            try {
                mBound = mContext.bindService(intent, this, Context.BIND_AUTO_CREATE);
            } catch (RuntimeException e) {
                finish(null);
                return;
            }
            if (!mBound) {
                finish(null);
                return;
            }
            mHandler.postDelayed(mTimeout, 30_000);
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            if (mFinished) return;
            try {
                IDecoderService.Stub.asInterface(service).decodeImage(mRequest,
                        new IDecoderServiceCallback.Stub() {
                            @Override
                            public void onDecodeImageDone(Bundle payload) {
                                Bitmap bitmap = payload == null ? null
                                        : payload.getParcelable(ImageDecoder.KEY_IMAGE_BITMAP);
                                mHandler.post(() -> finish(bitmap));
                            }
                        });
            } catch (RemoteException | RuntimeException e) {
                finish(null);
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            finish(null);
        }

        @Override
        public void onBindingDied(ComponentName name) {
            finish(null);
        }

        @Override
        public void onNullBinding(ComponentName name) {
            finish(null);
        }

        private void finish(@Nullable Bitmap bitmap) {
            if (mFinished) {
                if (bitmap != null) bitmap.recycle();
                return;
            }
            mFinished = true;
            mHandler.removeCallbacks(mTimeout);
            if (mBound) mContext.unbindService(this);
            mMemory.close();
            mCallback.onResult(bitmap);
        }
    }

    static @Nullable Bitmap decodeInService(Bundle request) {
        SharedMemory memory = request.getParcelable(KEY_IMAGE_BYTES);
        if (memory == null) return null;
        boolean contact = request.getBoolean(KEY_CONTACT_ICON);
        int limit = contact ? MAX_CONTACT_BYTES : MAX_WALLPAPER_BYTES;
        int desiredSize = Math.max(0, Math.min(request.getInt(KEY_DESIRED_SIZE),
                MAX_CONTACT_DIMENSION));
        try (memory) {
            int length = memory.getSize();
            if (length <= 0 || length > limit) return null;
            byte[] data = new byte[length];
            var buffer = memory.mapReadOnly();
            try {
                buffer.get(data);
            } finally {
                SharedMemory.unmap(buffer);
            }
            var options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (options.outWidth <= 0 || options.outHeight <= 0) return null;
            int dimension = contact ? MAX_CONTACT_DIMENSION : MAX_WALLPAPER_DIMENSION;
            int sample = 1;
            while ((options.outWidth + (long) sample - 1) / sample > dimension
                    || (options.outHeight + (long) sample - 1) / sample > dimension) {
                sample *= 2;
            }
            options.inSampleSize = sample;
            options.inJustDecodeBounds = false;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (bitmap == null) return null;
            int maxDecodedBytes = contact ? 4 * 1024 * 1024 : MAX_WALLPAPER_BYTES;
            if (bitmap.getByteCount() > maxDecodedBytes) {
                bitmap.recycle();
                return null;
            }
            if (contact && desiredSize > 0
                    && (bitmap.getWidth() != desiredSize || bitmap.getHeight() != desiredSize)) {
                Bitmap resized = Bitmap.createScaledBitmap(bitmap, desiredSize, desiredSize, true);
                if (resized != bitmap) bitmap.recycle();
                return resized;
            }
            return bitmap;
        } catch (ErrnoException | RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }
}

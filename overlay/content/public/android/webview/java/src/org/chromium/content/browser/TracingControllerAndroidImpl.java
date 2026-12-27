package org.chromium.content.browser;

import android.content.Context;
import android.util.Pair;
import android.webkit.TracingConfig;
import android.webkit.TracingController;

import org.chromium.base.Callback;
import org.chromium.base.Log;
import org.chromium.base.PathUtils;
import org.chromium.base.StrictModeContext;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.content.R;
import org.chromium.content_public.browser.TracingControllerAndroid;
import org.chromium.ui.widget.Toast;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPOutputStream;

@NullMarked
public final class TracingControllerAndroidImpl implements TracingControllerAndroid {
    private static final String TAG = "TracingController";
    private static final Map<String, Integer> CATEGORIES = createCategories();

    private final Context mContext;
    private @Nullable TracingController mController;
    private @Nullable String mOutputPath;
    private boolean mCompress;
    private boolean mShowToasts;
    private boolean mStopping;
    private boolean mSuccessful;

    public TracingControllerAndroidImpl(Context context) {
        mContext = context;
    }

    private static Map<String, Integer> createCategories() {
        Map<String, Integer> categories = new LinkedHashMap<>();
        categories.put("android_webview", TracingConfig.CATEGORIES_ANDROID_WEBVIEW);
        categories.put("web_developer", TracingConfig.CATEGORIES_WEB_DEVELOPER);
        categories.put("input_latency", TracingConfig.CATEGORIES_INPUT_LATENCY);
        categories.put("rendering", TracingConfig.CATEGORIES_RENDERING);
        categories.put("javascript_and_rendering", TracingConfig.CATEGORIES_JAVASCRIPT_AND_RENDERING);
        categories.put("disabled-by-default-frame_viewer", TracingConfig.CATEGORIES_FRAME_VIEWER);
        categories.put("disabled-by-default-all", TracingConfig.CATEGORIES_ALL);
        return categories;
    }

    @Override
    public boolean supportsProtobuf() {
        return false;
    }

    @Override
    public boolean supportsTraceBufferUsage() {
        return false;
    }

    @Override
    public boolean supportsTracingMode(String mode) {
        return mode.equals("record-until-full") || mode.equals("record-continuously");
    }

    @Override
    public boolean wasTraceSuccessful() {
        return mSuccessful;
    }

    @Override
    public boolean isTracing() {
        return mOutputPath != null;
    }

    @Override
    public @Nullable String getOutputPath() {
        return mOutputPath;
    }

    @Override
    public boolean startTracing(
            @Nullable String filename,
            boolean showToasts,
            String categories,
            String traceOptions,
            boolean compressFile,
            boolean useProtobuf) {
        if (isTracing() || useProtobuf || !supportsTracingMode(traceOptions)) return false;
        if (filename == null) {
            String directory = PathUtils.getDownloadsDirectory();
            if (directory.isEmpty()) return false;
            filename =
                    new File(
                                    directory,
                                    "chrome-profile-results-"
                                            + System.currentTimeMillis()
                                            + (compressFile ? ".json.gz" : ".json"))
                            .getPath();
        }
        TracingConfig.Builder builder = new TracingConfig.Builder();
        builder.setTracingMode(
                traceOptions.equals("record-continuously")
                        ? TracingConfig.RECORD_CONTINUOUSLY
                        : TracingConfig.RECORD_UNTIL_FULL);
        for (String category : categories.split(",")) {
            if (category.isEmpty()) continue;
            @Nullable Integer preset = CATEGORIES.get(category);
            if (preset != null) {
                builder.addCategories(preset.intValue());
            } else {
                builder.addCategories(category);
            }
        }
        TracingController controller = TracingController.getInstance();
        try {
            controller.start(builder.build());
        } catch (IllegalArgumentException | IllegalStateException e) {
            Log.e(TAG, "Could not start WebView tracing", e);
            return false;
        }
        mController = controller;
        mOutputPath = filename;
        mCompress = compressFile;
        mShowToasts = showToasts;
        mSuccessful = false;
        Log.i(TAG, "Profiler started: %s", categories);
        showToast(mContext.getString(R.string.profiler_started_toast) + ": " + categories);
        return true;
    }

    @Override
    public void stopTracing(@Nullable Callback<Void> callback) {
        @Nullable TracingController controller = mController;
        @Nullable String filename = mOutputPath;
        if (controller == null || filename == null || mStopping) return;
        mStopping = true;
        ExecutorService executor = Executors.newSingleThreadExecutor();
        TraceOutput output = new TraceOutput(filename, mCompress, executor, callback);
        if (!controller.stop(output, executor)) output.abort();
    }

    @Override
    public boolean getKnownCategories(Callback<String[]> callback) {
        mContext.getMainExecutor()
                .execute(() -> callback.onResult(CATEGORIES.keySet().toArray(new String[0])));
        return true;
    }

    @Override
    public boolean getTraceBufferUsage(Callback<Pair<Float, Long>> callback) {
        return false;
    }

    @Override
    public void destroy() {
        @Nullable TracingController controller = mController;
        if (controller != null && !mStopping) {
            controller.stop(null, mContext.getMainExecutor());
            mController = null;
            mOutputPath = null;
        }
    }

    private void showToast(String message) {
        if (mShowToasts) Toast.makeText(mContext, message, Toast.LENGTH_SHORT).show();
    }

    private final class TraceOutput extends OutputStream {
        private final String mFilename;
        private final boolean mCompressed;
        private final ExecutorService mExecutor;
        private final @Nullable Callback<Void> mCallback;
        private @Nullable OutputStream mStream;
        private boolean mFailed;
        private boolean mClosed;
        private long mBytes;

        TraceOutput(
                String filename,
                boolean compressed,
                ExecutorService executor,
                @Nullable Callback<Void> callback) {
            mFilename = filename;
            mCompressed = compressed;
            mExecutor = executor;
            mCallback = callback;
        }

        private OutputStream open() throws IOException {
            @Nullable OutputStream stream = mStream;
            if (stream == null) {
                OutputStream file = new BufferedOutputStream(new FileOutputStream(mFilename));
                try {
                    stream = mCompressed ? new GZIPOutputStream(file) : file;
                } catch (IOException e) {
                    file.close();
                    throw e;
                }
                mStream = stream;
            }
            return stream;
        }

        @Override
        public void write(int value) {
            write(new byte[] {(byte) value}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) {
            if (mClosed || mFailed) return;
            try {
                open().write(bytes, offset, length);
                mBytes += length;
            } catch (IOException e) {
                mFailed = true;
                Log.e(TAG, "Could not write trace data", e);
            }
        }

        void abort() {
            mFailed = true;
            close();
        }

        @Override
        public void close() {
            if (mClosed) return;
            mClosed = true;
            try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
                if (mStream != null) mStream.close();
            } catch (IOException e) {
                mFailed = true;
                Log.e(TAG, "Could not close trace output", e);
            }
            boolean success = !mFailed && mBytes > 0;
            mContext.getMainExecutor()
                    .execute(
                            () -> {
                                mSuccessful = success;
                                mController = null;
                                mOutputPath = null;
                                mStopping = false;
                                if (success) {
                                    Log.i(TAG, "Profiler finished. Results are in %s.", mFilename);
                                    showToast(mContext.getString(
                                            R.string.profiler_stopped_toast, mFilename));
                                } else {
                                    showToast(mContext.getString(R.string.profiler_error_toast));
                                }
                                Callback.runNullSafe(mCallback, null);
                            });
            mExecutor.shutdown();
        }
    }
}

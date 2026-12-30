package org.chromium.chrome.browser.engine.webview;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient.FileChooserParams;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PageFileChooserRequest;
import org.chromium.chrome.browser.engine.PageFileChooserRequest.Mode;
import org.chromium.chrome.browser.engine.PageLoadObserver;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

@NullMarked
final class WebViewFileChooser {
    private record Pending(
            Object token, PageFileChooserRequest request, ValueCallback<Uri[]> callback) {}

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Supplier<PageLoadObserver> mObserver;
    private @Nullable Pending mPending;

    WebViewFileChooser(Supplier<PageLoadObserver> observer) {
        mObserver = observer;
    }

    void request(ValueCallback<Uri[]> callback, FileChooserParams params) {
        Mode mode =
                switch (params.getMode()) {
                    case FileChooserParams.MODE_OPEN -> Mode.OPEN;
                    case FileChooserParams.MODE_OPEN_MULTIPLE -> Mode.OPEN_MULTIPLE;
                    case FileChooserParams.MODE_OPEN_FOLDER -> Mode.OPEN_FOLDER;
                    case FileChooserParams.MODE_SAVE -> Mode.SAVE;
                    default -> null;
                };
        if (mPending != null || mode == null) {
            callback.onReceiveValue(null);
            return;
        }

        boolean readWrite =
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN
                        && params.getPermissionMode()
                                == FileChooserParams.PERMISSION_MODE_READ_WRITE;
        request(callback, mode, Arrays.asList(params.getAcceptTypes()), params.isCaptureEnabled(),
                readWrite, params.getFilenameHint());
    }

    void request(ValueCallback<Uri[]> callback, Mode mode, List<String> accepted, boolean capture,
            boolean readWrite, @Nullable String name) {
        if (mPending != null) {
            callback.onReceiveValue(null);
            return;
        }
        Object token = new Object();
        var request =
                new PageFileChooserRequest(
                        mode,
                        accepted, capture, readWrite, name,
                        files -> {
                            if (Looper.myLooper() == mHandler.getLooper()) complete(token, files);
                            else mHandler.post(() -> complete(token, files));
                        });
        mPending = new Pending(token, request, callback);
        mObserver.get().onPageFileChooserRequested(request);
    }

    void cancel() {
        Pending pending = mPending;
        if (pending == null) return;
        mPending = null;
        pending.callback().onReceiveValue(null);
        mObserver.get().onPageFileChooserCanceled(pending.request());
    }

    private void complete(Object token, @Nullable List<Uri> files) {
        Pending pending = mPending;
        if (pending == null || pending.token() != token) return;
        mPending = null;
        pending.callback().onReceiveValue(selection(pending.request().mode(), files));
    }

    private static Uri @Nullable [] selection(Mode mode, @Nullable List<Uri> files) {
        if (files == null || files.isEmpty() || (files.size() != 1 && mode != Mode.OPEN_MULTIPLE)) {
            return null;
        }
        Uri[] selection = new Uri[files.size()];
        for (int i = 0; i < selection.length; i++) {
            Uri uri = files.get(i).normalizeScheme();
            if (!uri.isHierarchical()) return null;
            if (ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
                if (uri.getAuthority() == null || uri.getAuthority().isEmpty()) return null;
            } else if (!ContentResolver.SCHEME_FILE.equals(uri.getScheme())
                    || (uri.getAuthority() != null && !uri.getAuthority().isEmpty())
                    || uri.getPath() == null
                    || !uri.getPath().startsWith("/")) {
                return null;
            }
            selection[i] = uri;
        }
        return selection;
    }
}

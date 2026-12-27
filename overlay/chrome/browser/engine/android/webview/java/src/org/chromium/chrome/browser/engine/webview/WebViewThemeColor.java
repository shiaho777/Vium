package org.chromium.chrome.browser.engine.webview;

import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.WebView;

import org.json.JSONObject;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PageLoadObserver;

import java.util.function.Supplier;

@NullMarked
final class WebViewThemeColor {
    private static final long REFRESH_INTERVAL_MS = 700;
    private static final String READ_THEME_COLOR =
            """
            const elements = document.querySelectorAll('meta[name="theme-color" i]');
            if (!elements.length) return 0;
            const canvas = document.createElement('canvas');
            canvas.width = canvas.height = 1;
            const context = canvas.getContext('2d', {willReadFrequently: true});
            if (!context) return 0;
            for (const element of elements) {
              const media = (element.getAttribute('media') || '').trim();
              if (media && !matchMedia(media).matches) continue;
              const value = (element.getAttribute('content') || '').trim();
              if (!value || value.toLowerCase() === 'currentcolor') continue;
              context.fillStyle = '#010203';
              context.fillStyle = value;
              const first = context.fillStyle;
              context.fillStyle = '#040506';
              context.fillStyle = value;
              if (context.fillStyle !== first) continue;
              if (first.startsWith('#')) return (parseInt(first.slice(1), 16) | 0xff000000);
              if (first.startsWith('rgba(')) {
                const [red, green, blue, alpha] = first.slice(5, -1).split(',').map(Number);
                return (Math.round(alpha * 255) << 24) | (red << 16) | (green << 8) | blue;
              }
              context.fillRect(0, 0, 1, 1);
              const [red, green, blue, alpha] = context.getImageData(0, 0, 1, 1).data;
              return (alpha << 24) | (red << 16) | (green << 8) | blue;
            }
            return 0;
            """;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRead = this::readColor;
    private final Supplier<PageLoadObserver> mObserver;
    private @Nullable WebView mView;
    private @Nullable String mObservedUrl;
    private @Nullable String mScript;
    private int mLastColor = Color.TRANSPARENT;
    private long mRevision;

    WebViewThemeColor(Supplier<PageLoadObserver> observer) {
        mObserver = observer;
    }

    int getColor() {
        return mLastColor;
    }

    void observe(WebView view, String url) {
        if (view == mView && url.equals(mObservedUrl)) return;
        suspend();
        mView = view;
        mObservedUrl = url;
        mScript =
                "(() => { if (document.URL !== "
                        + JSONObject.quote(url)
                        + ") return null; "
                        + READ_THEME_COLOR
                        + "})()";
        mHandler.post(mRead);
    }

    void suspend() {
        mRevision++;
        mHandler.removeCallbacks(mRead);
        mView = null;
        mObservedUrl = null;
        mScript = null;
    }

    void clear() {
        suspend();
        publish(Color.TRANSPARENT);
    }

    private void readColor() {
        WebView view = mView;
        String script = mScript;
        if (view == null
                || script == null
                || !view.isAttachedToWindow()
                || !view.isShown()
                || view.getWindowVisibility() != View.VISIBLE) {
            suspend();
            return;
        }
        long revision = mRevision;
        view.evaluateJavascript(
                script,
                value -> {
                    if (revision != mRevision) return;
                    if (value != null && value.length() <= 11 && !"null".equals(value)) {
                        try {
                            publish(Integer.parseInt(value));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    if (revision == mRevision) mHandler.postDelayed(mRead, REFRESH_INTERVAL_MS);
                });
    }

    private void publish(int color) {
        if (color == mLastColor) return;
        mLastColor = color;
        mObserver.get().onPageThemeColorChanged(color);
    }
}

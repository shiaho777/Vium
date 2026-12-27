package org.chromium.chrome.browser.engine.webview;

import android.content.Context;
import android.content.MutableContextWrapper;
import android.net.Uri;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewCompat;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.util.function.Consumer;

@NullMarked
final class WebViewReaderPage {
    private static final String PAGE_URL = "https://reader.vium.invalid/";

    private final WebView mView;
    private final String mArticleScript;
    private final Runnable mOnShown;
    private boolean mArticleInstalled;
    private boolean mClosed;

    WebViewReaderPage(
            Context context,
            @Nullable String profileName,
            String articleScript,
            Consumer<String> openLink,
            Consumer<Float> onFontScaleChanged,
            Runnable onShown,
            Runnable onFailed) {
        mArticleScript = articleScript;
        mOnShown = onShown;
        mView = new WebView(new MutableContextWrapper(context));
        if (profileName != null) {
            try {
                WebViewCompat.setProfile(mView, profileName);
            } catch (IllegalStateException | IllegalArgumentException | UnsupportedOperationException e) {
                mView.destroy();
                throw e;
            }
        }
        var settings = mView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportMultipleWindows(false);
        mView.setWebViewClient(
                new WebViewClient() {
                    @Override
                    public void onPageFinished(WebView view, String url) {
                        if (mClosed || mArticleInstalled || !PAGE_URL.equals(url)) return;
                        mArticleInstalled = true;
                        update(
                                "(() => {\n" + mArticleScript + "\nreturn true;\n})()",
                                result -> {
                                    if ("true".equals(result)) mOnShown.run();
                                    else onFailed.run();
                                });
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                        if (!request.isForMainFrame()) return false;
                        Uri url = request.getUrl();
                        if (PAGE_URL.equals(url.buildUpon().fragment(null).build().toString())) {
                            return url.getFragment() == null;
                        }
                        String scheme = url.getScheme();
                        if (request.hasGesture() && ("https".equals(scheme) || "http".equals(scheme))) {
                            view.post(
                                    () -> {
                                        if (!mClosed) openLink.accept(url.toString());
                                    });
                        }
                        return true;
                    }

                    @Override
                    public @Nullable WebResourceResponse shouldInterceptRequest(
                            WebView view, WebResourceRequest request) {
                        Uri target = request.getUrl();
                        if (!"reader.vium.invalid".equals(target.getHost())) return null;
                        var segments = target.getPathSegments();
                        if (!request.isForMainFrame() && segments.size() == 2
                                && "savefontscaling".equals(segments.get(0))) {
                            try {
                                float scale = Float.parseFloat(segments.get(1));
                                if (scale >= 1.0f && scale <= 2.5f) {
                                    view.post(() -> {
                                        if (!mClosed) onFontScaleChanged.accept(scale);
                                    });
                                }
                            } catch (NumberFormatException e) {
                            }
                        }
                        if (request.isForMainFrame() && PAGE_URL.equals(target.toString())) {
                            return null;
                        }
                        return new WebResourceResponse(
                                "text/plain", null, new ByteArrayInputStream(new byte[0]));
                    }

                    @Override
                    public void onReceivedError(
                            WebView view, WebResourceRequest request, WebResourceError error) {
                        if (!mClosed && request.isForMainFrame()) onFailed.run();
                    }

                    @Override
                    public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                        if (!mClosed) onFailed.run();
                        return true;
                    }
                });
    }

    WebView getView() {
        return mView;
    }

    void load(String shell) {
        mView.loadDataWithBaseURL(PAGE_URL, shell, "text/html", "utf-8", PAGE_URL);
    }

    void reparent(Context context) {
        ((MutableContextWrapper) mView.getContext()).setBaseContext(context);
    }

    void update(String script, Consumer<@Nullable String> onResult) {
        if (mClosed) return;
        mView.evaluateJavascript(
                script,
                result -> {
                    if (!mClosed) onResult.accept(result);
                });
    }

    void close() {
        mClosed = true;
        mView.destroy();
    }
}

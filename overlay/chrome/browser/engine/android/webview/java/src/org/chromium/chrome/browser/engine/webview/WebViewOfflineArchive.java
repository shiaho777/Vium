package org.chromium.chrome.browser.engine.webview;

import android.content.Context;
import android.content.MutableContextWrapper;
import android.net.Uri;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.OfflineArchiveView;

import java.io.ByteArrayInputStream;
import java.util.function.Consumer;

@NullMarked
final class WebViewOfflineArchive implements OfflineArchiveView {
    private final WebView mView;
    private final Uri mUri;
    private boolean mClosed;

    WebViewOfflineArchive(Context context, Uri uri, Consumer<String> openLink, Runnable onFailed) {
        this(context, uri, openLink, () -> {}, onFailed);
    }

    WebViewOfflineArchive(
            Context context, Uri uri, Consumer<String> openLink, Runnable onLoaded, Runnable onFailed) {
        if (!"content".equals(uri.getScheme())) {
            throw new IllegalArgumentException("Archive must be a content URI");
        }
        mUri = uri;
        mView = new WebView(new MutableContextWrapper(context));
        var settings = mView.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setBlockNetworkLoads(true);
        mView.setWebViewClient(
                new WebViewClient() {
                    @Override
                    public void onPageFinished(WebView view, String url) {
                        if (!mClosed && uri.toString().equals(url)) onLoaded.run();
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                        Uri target = request.getUrl();
                        if (!request.isForMainFrame()) return true;
                        if (uri.equals(target.buildUpon().fragment(null).build())) return false;
                        String scheme = target.getScheme();
                        if (request.hasGesture() && ("https".equals(scheme) || "http".equals(scheme))) {
                            view.post(
                                    () -> {
                                        if (!mClosed) openLink.accept(target.toString());
                                    });
                        }
                        return true;
                    }

                    @Override
                    public @Nullable WebResourceResponse shouldInterceptRequest(
                            WebView view, WebResourceRequest request) {
                        if (request.isForMainFrame() && uri.equals(request.getUrl())) return null;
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

    @Override
    public WebView getView() {
        return mView;
    }

    void setWindowContext(Context context) {
        ((MutableContextWrapper) mView.getContext()).setBaseContext(context);
    }

    @Override
    public void reload() {
        if (!mClosed) mView.loadUrl(mUri.toString());
    }

    @Override
    public void close() {
        if (mClosed) return;
        mClosed = true;
        mView.destroy();
    }
}

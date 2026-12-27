package org.chromium.chrome.browser.engine.webview;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.MutableContextWrapper;
import android.net.Uri;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.OfflineErrorView;

import java.io.ByteArrayInputStream;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

@NullMarked
final class WebViewOfflineError implements OfflineErrorView, AutoCloseable {
    private static final String ORIGIN = "https://vium-error.invalid";
    private static final String BRIDGE = "viumError";
    private static final String CONTROLLER =
            """
            <script>
            const sendErrorAction = action => window.viumError.postMessage(action);
            window.errorPageController = {
              savePageForLater: () => sendErrorAction('save'),
              cancelSavePage: () => sendErrorAction('cancel'),
              downloadButtonClick: () => sendErrorAction('download'),
              reloadButtonClick: () => sendErrorAction('reload'),
              detailsButtonClick: () => {},
              diagnoseErrorsButtonClick: () => {},
              portalSigninButtonClick: () => {},
              updateEasterEggHighScore: score => sendErrorAction('score:' + score),
              resetEasterEggHighScore: () => sendErrorAction('score:0'),
              trackEasterEgg: () => {},
            };
            document.addEventListener('DOMContentLoaded', () => sendErrorAction('ready'));
            </script>
            """;

    private final WebView mView;
    private final MutableContextWrapper mContext;
    private final BiConsumer<OfflineErrorView, Action> mOnAction;
    private final IntConsumer mOnHighScoreChanged;
    private final Runnable mOnReady;
    private final Runnable mReload;
    private final int mHighScore;
    private boolean mReady;
    private boolean mStateAvailable;
    private boolean mScheduled;
    private boolean mCanSchedule;
    private boolean mClosed;

    static boolean isSupported() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER);
    }

    @SuppressLint("SetJavaScriptEnabled")
    WebViewOfflineError(
            Context context,
            int highScore,
            BiConsumer<OfflineErrorView, Action> onAction,
            IntConsumer onHighScoreChanged,
            Runnable onReady,
            Runnable reload,
            Consumer<String> openLink,
            Runnable onRendererGone) {
        mContext = new MutableContextWrapper(context);
        mHighScore = highScore;
        mOnAction = onAction;
        mOnHighScoreChanged = onHighScoreChanged;
        mOnReady = onReady;
        mReload = reload;
        mView = new WebView(mContext);
        var settings = mView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        mView.setWebViewClient(
                new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                        Uri target = request.getUrl();
                        String scheme = target.getScheme();
                        if (!mClosed && request.isForMainFrame() && request.hasGesture()
                                && ("https".equals(scheme) || "http".equals(scheme))) {
                            view.post(() -> {
                                if (!mClosed) openLink.accept(target.toString());
                            });
                        }
                        return true;
                    }

                    @Override
                    public @Nullable WebResourceResponse shouldInterceptRequest(
                            WebView view, WebResourceRequest request) {
                        if ("data".equals(request.getUrl().getScheme())) return null;
                        return new WebResourceResponse(
                                "text/plain", null, new ByteArrayInputStream(new byte[0]));
                    }

                    @Override
                    public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                        if (!mClosed) onRendererGone.run();
                        return true;
                    }
                });
        WebViewCompat.addWebMessageListener(
                mView,
                BRIDGE,
                Set.of(ORIGIN),
                (view, message, origin, mainFrame, reply) -> {
                    if (mClosed || !mainFrame || !ORIGIN.equals(origin.toString())) return;
                    String action = message.getData();
                    if (action != null) onMessage(action);
                });
    }

    void load(String html) {
        mView.loadDataWithBaseURL(ORIGIN + "/", html + CONTROLLER, "text/html", "UTF-8", null);
    }

    WebView getView() {
        return mView;
    }

    void setWindowContext(Context context) {
        mContext.setBaseContext(context);
    }

    private void onMessage(String action) {
        switch (action) {
            case "ready" -> {
                if (mReady) return;
                mReady = true;
                mView.evaluateJavascript(
                        "window.initializeEasterEggHighScore?.(" + mHighScore + ")", null);
                displayAutoFetchState();
                mOnReady.run();
            }
            case "save" -> mOnAction.accept(this, Action.SAVE_FOR_LATER);
            case "cancel" -> mOnAction.accept(this, Action.CANCEL_SAVE);
            case "download" -> mOnAction.accept(this, Action.DOWNLOAD);
            case "reload" -> mReload.run();
            default -> {
                if (!action.startsWith("score:")) return;
                try {
                    int score = Integer.parseInt(action.substring("score:".length()));
                    if (score >= 0) mOnHighScoreChanged.accept(score);
                } catch (NumberFormatException invalidScore) {
                }
            }
        }
    }

    @Override
    public void updateAutoFetchState(boolean scheduled, boolean canSchedule) {
        mScheduled = scheduled;
        mCanSchedule = canSchedule;
        mStateAvailable = true;
        displayAutoFetchState();
    }

    private void displayAutoFetchState() {
        if (mClosed || !mReady || !mStateAvailable) return;
        mView.evaluateJavascript(
                "window.setAutoFetchState?.(" + mScheduled + "," + mCanSchedule + ")", null);
    }

    @Override
    public void close() {
        if (mClosed) return;
        mClosed = true;
        WebViewCompat.removeWebMessageListener(mView, BRIDGE);
        mView.destroy();
    }
}

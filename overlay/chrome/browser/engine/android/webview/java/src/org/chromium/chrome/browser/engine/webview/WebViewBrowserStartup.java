package org.chromium.chrome.browser.engine.webview;

import android.content.Context;
import android.os.Looper;
import android.webkit.WebView;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewOutcomeReceiver;
import androidx.webkit.WebViewStartUpConfig;
import androidx.webkit.WebViewStartUpResult;
import androidx.webkit.WebViewStartupException;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.BrowserStartup;
import org.chromium.chrome.browser.engine.PagePermissionSettings;

import java.util.concurrent.Executor;
import java.util.function.Consumer;

@NullMarked
public final class WebViewBrowserStartup implements BrowserStartup {
    private final Context mApplicationContext;
    private final Executor mStartupExecutor;
    private final Runnable mInitializeApplicationRuntime;
    private boolean mStarted;

    public WebViewBrowserStartup(Context context, Executor startupExecutor) {
        this(context, startupExecutor, () -> {});
    }

    public WebViewBrowserStartup(
            Context context, Executor startupExecutor, Runnable initializeApplicationRuntime) {
        mApplicationContext = context.getApplicationContext();
        mStartupExecutor = startupExecutor;
        mInitializeApplicationRuntime = initializeApplicationRuntime;
    }

    @Override
    public ProfilePageSessions getProfilePageSessions() {
        return (regularId, offTheRecordId) ->
                WebViewProfileSessions.getInstance(mApplicationContext)
                        .getPageSessionFactory(regularId, offTheRecordId);
    }

    @Override
    public PagePermissionSettings.@Nullable Store getSitePermissionStore(
            @Nullable String regularId, @Nullable String offTheRecordId) {
        return WebViewProfileSessions.getInstance(mApplicationContext)
                .getSitePermissions(regularId, offTheRecordId);
    }

    @Override
    public boolean usesNativeProfileManager() {
        return false;
    }

    @Override
    public boolean usesAndroidViewCompositor() {
        return true;
    }

    @Override
    public void prepareProfilePreconnect(@Nullable String regularId) {
        if (mStarted && EngineRegistry.SYSTEM.equals(EngineRegistry.selected(mApplicationContext))) {
            WebViewProfileSessions.getInstance(mApplicationContext)
                    .prepareProfilePreconnect(regularId);
        }
    }

    @Override
    public boolean preconnect(@Nullable String regularId, String url) {
        return mStarted && EngineRegistry.SYSTEM.equals(EngineRegistry.selected(mApplicationContext))
                && WebViewProfileSessions.getInstance(mApplicationContext)
                        .preconnect(regularId, url);
    }

    @Override
    public boolean prefetch(@Nullable String regularId, String url) {
        return mStarted && EngineRegistry.SYSTEM.equals(EngineRegistry.selected(mApplicationContext))
                && WebViewProfileSessions.getInstance(mApplicationContext)
                        .prefetch(regularId, url);
    }

    @Override
    public void setProfileNetworkRestrictions(boolean blockRegular, boolean blockPrivate) {
        WebViewProfileSessions.getInstance(mApplicationContext)
                .setNetworkRestrictions(blockRegular, blockPrivate);
    }

    @Override
    public void clearSessionCookiesAfterDeviceReboot() {
        if (mStarted) {
            WebViewProfileSessions.getInstance(mApplicationContext)
                    .clearSessionCookiesAfterDeviceReboot(mStartupExecutor);
        }
    }

    @Override
    public void flushPersistentProfileData() {
        if (mStarted) {
            WebViewProfileSessions.getInstance(mApplicationContext)
                    .flushRegularCookies(mStartupExecutor, null);
        }
    }

    @Override
    public void runAfterFlushingProfileData(Runnable onComplete) {
        if (mStarted) {
            WebViewProfileSessions.getInstance(mApplicationContext)
                    .flushRegularCookies(mStartupExecutor, onComplete);
        } else {
            onComplete.run();
        }
    }

    @Override
    public void prepareAsync(Executor executor, Consumer<@Nullable Exception> onComplete) {
        startWebView(executor, false, onComplete);
    }

    @Override
    public void startAsync(
            boolean startGpuProcess,
            boolean minimalBrowser,
            Runnable onSuccess,
            Consumer<@Nullable Exception> onFailure) {
        startWebView(
                mStartupExecutor,
                true,
                failure -> {
                    if (failure != null) {
                        onFailure.accept(failure);
                        return;
                    }
                    try {
                        finishStartup();
                    } catch (RuntimeException profileFailure) {
                        onFailure.accept(profileFailure);
                        return;
                    }
                    onSuccess.run();
                });
    }

    @Override
    public void startSynchronously(boolean startGpuProcess) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            throw new IllegalStateException("WebView startup requires the main thread");
        }
        if (mStarted) return;
        new WebView(mApplicationContext).destroy();
        finishStartup();
    }

    private void finishStartup() {
        if (mStarted) return;
        mInitializeApplicationRuntime.run();
        WebViewProfileSessions.getInstance(mApplicationContext);
        mStarted = true;
    }

    private void startWebView(
            Executor executor, boolean runUiTasks, Consumer<@Nullable Exception> onComplete) {
        var config =
                new WebViewStartUpConfig.Builder(executor)
                        .setShouldRunUiThreadStartUpTasks(runUiTasks)
                        .build();
        try {
            WebViewCompat.startUpWebView(
                    mApplicationContext,
                    config,
                    new WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException>() {
                        @Override
                        public void onResult(WebViewStartUpResult result) {
                            onComplete.accept(null);
                        }

                        @Override
                        public void onError(WebViewStartupException failure) {
                            onComplete.accept(failure);
                        }
                    });
        } catch (RuntimeException failure) {
            mApplicationContext.getMainExecutor().execute(() -> onComplete.accept(failure));
        }
    }
}

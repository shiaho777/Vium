package org.chromium.chrome.browser.engine.testing;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.provider.Settings;
import android.util.AtomicFile;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebStorageCompat;
import androidx.webkit.WebViewFeature;

import org.chromium.chrome.browser.engine.BrowserStartup;
import org.chromium.chrome.browser.engine.PageLoadObserver;
import org.chromium.chrome.browser.engine.webview.WebViewBrowserStartup;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class WebViewProviderCheck extends Instrumentation {
    private static final String ORIGIN = "https://vium-provider-check.test";
    private static final String OTHER_SITE = "https://vium-other-site.test";
    private static final String FIRST_PAGE = ORIGIN + "/first";
    private static final String SECOND_PAGE = ORIGIN + "/second";
    private static final String THIRD_PAGE = ORIGIN + "/third";
    private static final String REGULAR_PROFILE = "vium-provider-check-regular";
    private static final String PRIVATE_PROFILE = "vium-provider-check-private";
    private static final String COOKIE_REBOOT_SITE = "https://vium-cookie-reboot.test/";
    private static final String PROFILE_FLUSH_SITE = "https://vium-profile-flush.test/";
    private static final int MAX_HISTORY_FIXTURE_BYTES = 1024 * 1024;
    private String mStage;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        mStage = arguments.getString("stage", "provider");
        start();
    }

    @Override
    public void onStart() {
        Bundle results = new Bundle();
        results.putInt("android_api", Build.VERSION.SDK_INT);
        try {
            if ("android-view-compositor".equals(mStage)) {
                new AndroidViewFrameSchedulerCheck(this).run();
                results.putString("android_view_compositor", "passed");
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("startup".equals(mStage) || "startup-sync".equals(mStage)) {
                checkStartup("startup-sync".equals(mStage), results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if (mStage.startsWith("cookie-reboot-")) {
                checkSessionCookiesAfterReboot(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("profile-flush".equals(mStage) || "profile-flush-restart".equals(mStage)) {
                checkPersistentProfileFlush("profile-flush-restart".equals(mStage), results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            PackageInfo provider = onMain(WebView::getCurrentWebViewPackage);
            require(provider != null, "No system WebView provider");
            String providerId = provider.packageName + " " + provider.versionName;
            results.putString("provider", providerId);

            for (String feature :
                    new String[] {
                        WebViewFeature.MULTI_PROFILE,
                        WebViewFeature.DELETE_BROWSING_DATA,
                        WebViewFeature.NAVIGATION_LISTENER,
                        WebViewFeature.WEB_AUTHENTICATION
                    }) {
                results.putBoolean(
                        feature, onMain(() -> WebViewFeature.isFeatureSupported(feature)));
            }

            if ("engine".equals(mStage) || "engine-restart".equals(mStage)) {
                new WebViewPageSessionCheck(this)
                        .run(
                                "engine-restart".equals(mStage),
                                results.getBoolean(WebViewFeature.MULTI_PROFILE),
                                results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("profile-data-delete".equals(mStage)) {
                new WebViewPageSessionCheck(this).runProfileDataDeletion(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("profile-site-settings".equals(mStage)) {
                new WebViewPageSessionCheck(this).runSiteSettingsDeletion(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("profile-network-restrictions".equals(mStage)) {
                new WebViewPageSessionCheck(this).runNetworkRestrictionCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("page-safe-browsing".equals(mStage)) {
                new WebViewPageSessionCheck(this).runSafeBrowsingPreferenceCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("page-find".equals(mStage)) {
                new WebViewPageSessionCheck(this).runFindInPageCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("page-third-party-cookies".equals(mStage)) {
                new WebViewPageSessionCheck(this).runThirdPartyCookiePreferenceCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("profile-network-warmup".equals(mStage)) {
                new WebViewPageSessionCheck(this).runNetworkWarmupCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("payment-request".equals(mStage)) {
                new WebViewPageSessionCheck(this).runPaymentRequestCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("page-zoom".equals(mStage)) {
                new WebViewPageSessionCheck(this).runPageZoomCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("page-keyboard".equals(mStage)) {
                new WebViewPageSessionCheck(this).runPageKeyboardCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("external-navigation".equals(mStage)) {
                new WebViewPageSessionCheck(this).runExternalNavigationCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("opaque-app-navigation".equals(mStage)) {
                new WebViewPageSessionCheck(this).runOpaqueAppNavigationCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("page-fullscreen".equals(mStage)) {
                new WebViewPageSessionCheck(this).runPageFullscreenCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("reader-presentation".equals(mStage)) {
                new WebViewPageSessionCheck(this).runReaderPresentationCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("page-action-mode".equals(mStage)) {
                new WebViewPageSessionCheck(this).runPageActionModeCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("service-worker".equals(mStage)) {
                new WebViewPageSessionCheck(this).runServiceWorkerCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("page-duplicate".equals(mStage)) {
                new WebViewPageSessionCheck(this).runPageDuplicateCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("site-sound".equals(mStage)) {
                new WebViewPageSessionCheck(this).runSiteSoundCheck(results);
                finish(Activity.RESULT_OK, results);
                return;
            }
            if ("verify-restart".equals(mStage)) {
                if (results.getBoolean(WebViewFeature.MULTI_PROFILE)) {
                    checkProfileAfterRestart();
                    results.putString("private_profile_cleanup_after_restart", "passed");
                } else {
                    results.putString("private_profile_cleanup_after_restart", "unsupported");
                }
                checkRestoredHistory(readHistoryFixture(providerId));
                results.putString("restored_history_after_restart", "passed");
            } else {
                Bundle history = captureHistory();
                writeHistoryFixture(history, providerId);
                checkRestoredHistory(history);
                results.putString("restored_history", "passed");
                if (results.getBoolean(WebViewFeature.MULTI_PROFILE)) {
                    checkProfileIsolation(results);
                    SystemClock.sleep(12_000);
                } else {
                    results.putString("profile_isolation", "unsupported");
                    results.putString("site_data_deletion", "unsupported");
                }
            }
            finish(Activity.RESULT_OK, results);
        } catch (Exception | AssertionError failure) {
            results.putString("failure", Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, results);
        }
    }

    private void checkStartup(boolean synchronous, Bundle results) throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        try {
            var appInitializations = new AtomicInteger();
            BrowserStartup startup =
                    new WebViewBrowserStartup(
                            getTargetContext(),
                            executor,
                            () -> {
                                require(
                                        Looper.myLooper() == Looper.getMainLooper(),
                                        "Application runtime started off the UI thread");
                                appInitializations.incrementAndGet();
                            });
            if (synchronous) {
                onMain(() -> startup.startSynchronously(false));
                results.putString("startup_sync", "passed");
            } else {
                var preparation = new CompletableFuture<Boolean>();
                onMain(
                        () ->
                                startup.prepareAsync(
                                        executor,
                                        failure -> completeStartupCheck(preparation, failure)));
                preparation.get(30, TimeUnit.SECONDS);
                require(appInitializations.get() == 0, "WebView preparation started app runtime");
                results.putString("startup_prepare", "passed");
                awaitAsyncStartup(startup);
                results.putString("startup_async", "passed");
            }
            require(appInitializations.get() == 1, "App runtime was not ready at startup");
            awaitAsyncStartup(startup);
            onMain(() -> startup.startSynchronously(false));
            require(appInitializations.get() == 1, "Repeated startup reinitialized app runtime");
            results.putString("application_runtime_order", "passed");
            results.putString("startup_repeat", "passed");
            PackageInfo provider = onMain(WebView::getCurrentWebViewPackage);
            require(provider != null, "No system WebView provider after startup");
            results.putString("provider", provider.packageName + " " + provider.versionName);
            WebView view = onMain(() -> new WebView(getTargetContext()));
            try {
                loadPage(view, FIRST_PAGE);
                results.putString("startup_navigation", "passed");
            } finally {
                onMain(view::destroy);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private void checkSessionCookiesAfterReboot(Bundle results) throws Exception {
        boolean seed = "cookie-reboot-seed".equals(mStage);
        boolean rebooted = "cookie-reboot-verify".equals(mStage);
        require(
                seed || rebooted || "cookie-reboot-same-boot".equals(mStage),
                "Unknown cookie stage");
        var context = getTargetContext();
        int currentBoot =
                Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT);
        var preferences = context.getSharedPreferences("vium_webview_cookie_cleanup", 0);
        var executor = Executors.newSingleThreadExecutor();
        try {
            BrowserStartup startup = new WebViewBrowserStartup(context, executor);
            onMain(() -> startup.startSynchronously(false));
            CookieManager[] owned =
                    onMain(
                            () ->
                                    new CookieManager[] {
                                        CookieManager.getInstance(),
                                        ProfileStore.getInstance()
                                                .getOrCreateProfile("vium-regular-reboot-a")
                                                .getCookieManager(),
                                        ProfileStore.getInstance()
                                                .getOrCreateProfile("vium-regular-reboot-b")
                                                .getCookieManager()
                                    });
            CookieManager unrelated =
                    onMain(
                            () ->
                                    ProfileStore.getInstance()
                                            .getOrCreateProfile("unrelated-cookie-reboot-test")
                                            .getCookieManager());

            if (!seed) {
                require(
                        (preferences.getInt("named_profiles_boot", -1) != currentBoot) == rebooted,
                        "Unexpected Android boot count");
                for (CookieManager cookies : owned) assertRebootCookies(cookies, true);
                assertRebootCookies(unrelated, true);
            }
            onMain(
                    () -> {
                        startup.clearSessionCookiesAfterDeviceReboot();
                        startup.clearSessionCookiesAfterDeviceReboot();
                    });
            long deadline = SystemClock.elapsedRealtime() + TimeUnit.SECONDS.toMillis(15);
            while (preferences.getInt("default_profile_boot", -1) != currentBoot
                    || preferences.getInt("named_profiles_boot", -1) != currentBoot) {
                require(SystemClock.elapsedRealtime() < deadline, "Cookie cleanup did not finish");
                SystemClock.sleep(25);
            }
            executor.submit(() -> {}).get(15, TimeUnit.SECONDS);

            if (seed) {
                for (CookieManager cookies : owned) seedRebootCookies(cookies);
                seedRebootCookies(unrelated);
            }
            for (CookieManager cookies : owned) assertRebootCookies(cookies, !rebooted);
            assertRebootCookies(unrelated, true);
            results.putInt("cookie_boot_count", currentBoot);
            results.putString(mStage, "passed");
        } finally {
            executor.shutdownNow();
        }
    }

    private void checkPersistentProfileFlush(boolean restarted, Bundle results) throws Exception {
        var taskQueue = new LinkedBlockingQueue<Runnable>();
        var context = getTargetContext();
        BrowserStartup startup = new WebViewBrowserStartup(context, taskQueue::add);
        onMain(() -> startup.startSynchronously(false));
        CookieManager cookies = onMain(CookieManager::getInstance);
        if (restarted) {
            String value = onMain(() -> cookies.getCookie(PROFILE_FLUSH_SITE));
            require(value != null && value.contains("flushed=1"), "Cookie missing after restart");
            results.putString("profile_flush_after_restart", "passed");
            return;
        }

        var session =
                onMain(
                        () ->
                                startup.getProfilePageSessions()
                                        .getFactory(null, null)
                                        .create(context, view -> {}, new PageLoadObserver() {}));
        try {
            var written = new CompletableFuture<Boolean>();
            onMain(
                    () ->
                            cookies.setCookie(
                                    PROFILE_FLUSH_SITE,
                                    "flushed=1; Max-Age=86400; Secure",
                                    written::complete));
            require(written.get(15, TimeUnit.SECONDS), "Cookie rejected");

            var completed = new CompletableFuture<Boolean>();
            onMain(
                    () ->
                            startup.runAfterFlushingProfileData(
                                    () ->
                                            completed.complete(
                                                    Looper.myLooper() == Looper.getMainLooper())));
            Runnable flush = taskQueue.poll(15, TimeUnit.SECONDS);
            require(flush != null, "Cookie flush was not scheduled");
            require(!completed.isDone(), "Completion ran before the cookie flush");
            flush.run();
            require(completed.get(15, TimeUnit.SECONDS), "Completion used the wrong thread");
            results.putString("profile_flush_before_restart", "passed");
        } finally {
            onMain(session::close);
        }
    }

    private void seedRebootCookies(CookieManager cookies) throws Exception {
        for (String cookie :
                new String[] {"session=1; Secure", "persistent=1; Max-Age=86400; Secure"}) {
            var written = new CompletableFuture<Boolean>();
            onMain(() -> cookies.setCookie(COOKIE_REBOOT_SITE, cookie, written::complete));
            require(written.get(15, TimeUnit.SECONDS), "Cookie rejected");
        }
        cookies.flush();
    }

    private void assertRebootCookies(CookieManager cookies, boolean sessionExpected)
            throws Exception {
        String value = onMain(() -> cookies.getCookie(COOKIE_REBOOT_SITE));
        require(value != null && value.contains("persistent=1"), "Persistent cookie is missing");
        require(
                value.contains("session=1") == sessionExpected,
                "Unexpected session cookie: " + value);
    }

    private void awaitAsyncStartup(BrowserStartup startup) throws Exception {
        var started = new CompletableFuture<Boolean>();
        onMain(
                () ->
                        startup.startAsync(
                                false,
                                false,
                                () -> completeStartupCheck(started, null),
                                failure ->
                                        completeStartupCheck(
                                                started,
                                                failure != null
                                                        ? failure
                                                        : new IllegalStateException(
                                                                "WebView startup failed"))));
        started.get(30, TimeUnit.SECONDS);
    }

    private static void completeStartupCheck(CompletableFuture<Boolean> result, Exception failure) {
        if (failure != null) {
            result.completeExceptionally(failure);
        } else if (Looper.myLooper() != Looper.getMainLooper()) {
            result.completeExceptionally(new IllegalStateException("Not on the main thread"));
        } else {
            result.complete(true);
        }
    }

    private Bundle captureHistory() throws Exception {
        WebView original = onMain(() -> new WebView(getTargetContext()));
        Bundle saved = new Bundle();
        try {
            loadPage(original, FIRST_PAGE);
            loadPage(original, SECOND_PAGE);
            loadPage(original, THIRD_PAGE);
            navigate(original, SECOND_PAGE, WebView::goBack);
            onMain(
                    () -> {
                        var history = original.saveState(saved);
                        require(history != null && history.getSize() == 3, "History not saved");
                        require(history.getCurrentIndex() == 1, "Incorrect saved history position");
                    });
        } finally {
            onMain(original::destroy);
        }
        return saved;
    }

    private void checkRestoredHistory(Bundle saved) throws Exception {
        WebView restored = onMain(() -> new WebView(getTargetContext()));
        try {
            onMain(
                    () -> {
                        var history = restored.restoreState(saved);
                        require(history != null && history.getSize() == 3, "History not restored");
                        require(history.getCurrentIndex() == 1, "Incorrect current history entry");
                        require(
                                FIRST_PAGE.equals(history.getItemAtIndex(0).getUrl()),
                                "Missing back entry");
                        require(
                                SECOND_PAGE.equals(history.getCurrentItem().getUrl()),
                                "Incorrect URL");
                        require(
                                THIRD_PAGE.equals(history.getItemAtIndex(2).getUrl()),
                                "Missing forward entry");
                    });
            navigate(restored, FIRST_PAGE, WebView::goBack);
            navigate(restored, SECOND_PAGE, WebView::goForward);
            navigate(restored, THIRD_PAGE, WebView::goForward);
        } finally {
            onMain(restored::destroy);
        }
    }

    private void loadPage(WebView webView, String url) throws Exception {
        navigate(webView, url, view -> view.loadUrl(url));
    }

    private void navigate(WebView webView, String url, Consumer<WebView> navigation)
            throws Exception {
        CompletableFuture<String> finished = new CompletableFuture<>();
        onMain(
                () -> {
                    webView.setWebViewClient(
                            new WebViewClient() {
                                @Override
                                public WebResourceResponse shouldInterceptRequest(
                                        WebView view, WebResourceRequest request) {
                                    byte[] html =
                                            "<!doctype html><title>Vium navigation fixture</title>"
                                                    .getBytes(StandardCharsets.UTF_8);
                                    return new WebResourceResponse(
                                            "text/html", "UTF-8", new ByteArrayInputStream(html));
                                }

                                @Override
                                public void onPageFinished(WebView view, String loadedUrl) {
                                    if (url.equals(loadedUrl)) finished.complete(loadedUrl);
                                }
                            });
                    navigation.accept(webView);
                });
        finished.get(15, TimeUnit.SECONDS);
    }

    private AtomicFile historyFixtureFile() {
        return new AtomicFile(new File(getTargetContext().getFilesDir(), "provider-history.bin"));
    }

    private void writeHistoryFixture(Bundle history, String providerId) throws IOException {
        require(history.size() == 1, "Unexpected WebView history bundle contents");
        String key = history.keySet().iterator().next();
        byte[] bytes = history.getByteArray(key);
        require(bytes != null, "WebView history entry is not a byte array");
        require(bytes.length <= MAX_HISTORY_FIXTURE_BYTES, "History fixture too large");

        AtomicFile file = historyFixtureFile();
        var stream = file.startWrite();
        try {
            var output = new DataOutputStream(stream);
            output.writeUTF(providerId);
            output.writeUTF(key);
            output.writeInt(bytes.length);
            output.write(bytes);
            output.flush();
            file.finishWrite(stream);
        } catch (IOException | RuntimeException failure) {
            file.failWrite(stream);
            throw failure;
        }
    }

    private Bundle readHistoryFixture(String providerId) throws IOException {
        try (var input = new DataInputStream(historyFixtureFile().openRead())) {
            require(
                    providerId.equals(input.readUTF()),
                    "WebView provider changed during the check");
            String key = input.readUTF();
            int size = input.readInt();
            require(size > 0 && size <= MAX_HISTORY_FIXTURE_BYTES, "Invalid history fixture size");
            byte[] bytes = new byte[size];
            input.readFully(bytes);
            require(input.read() == -1, "Unexpected history fixture data");
            Bundle history = new Bundle();
            history.putByteArray(key, bytes);
            return history;
        }
    }

    private void checkProfileIsolation(Bundle results) throws Exception {
        ProfileStore store = onMain(ProfileStore::getInstance);
        Profile regular = onMain(() -> store.getOrCreateProfile(REGULAR_PROFILE));
        Profile privateProfile = onMain(() -> store.getOrCreateProfile(PRIVATE_PROFILE));
        setCookie(regular, ORIGIN, "vium_regular");
        setCookie(privateProfile, ORIGIN, "vium_private");
        onMain(
                () -> {
                    require(hasCookie(regular, ORIGIN, "vium_regular"), "Regular cookie missing");
                    require(
                            !hasCookie(regular, ORIGIN, "vium_private"),
                            "Private cookie leaked to regular");
                    require(
                            hasCookie(privateProfile, ORIGIN, "vium_private"),
                            "Private cookie missing");
                    require(
                            !hasCookie(privateProfile, ORIGIN, "vium_regular"),
                            "Regular cookie leaked to private");
                });
        results.putString("profile_isolation", "passed");

        if (results.getBoolean(WebViewFeature.DELETE_BROWSING_DATA)) {
            setCookie(privateProfile, ORIGIN, "vium_second_cookie");
            setCookie(privateProfile, OTHER_SITE, "vium_control");
            CompletableFuture<Void> deleted = new CompletableFuture<>();
            onMain(
                    () -> {
                        WebStorageCompat.deleteBrowsingDataForSite(
                                privateProfile.getWebStorage(),
                                ORIGIN,
                                () -> deleted.complete(null));
                    });
            deleted.get(15, TimeUnit.SECONDS);
            onMain(
                    () -> {
                        require(
                                !hasCookie(privateProfile, ORIGIN, "vium_private"),
                                "Site cookie was not deleted");
                        require(
                                !hasCookie(privateProfile, ORIGIN, "vium_second_cookie"),
                                "Second site cookie was not deleted");
                        require(
                                hasCookie(privateProfile, OTHER_SITE, "vium_control"),
                                "Site deletion affected another site");
                        require(
                                hasCookie(regular, ORIGIN, "vium_regular"),
                                "Site deletion affected regular");
                    });
            results.putString("site_data_deletion", "passed");
        } else {
            results.putString("site_data_deletion", "unsupported");
        }

        setCookie(privateProfile, ORIGIN, "vium_private");
        onMain(
                () -> {
                    regular.getCookieManager().flush();
                    privateProfile.getCookieManager().flush();
                });
    }

    private void checkProfileAfterRestart() throws Exception {
        onMain(
                () -> {
                    ProfileStore store = ProfileStore.getInstance();
                    require(
                            store.deleteProfile(PRIVATE_PROFILE),
                            "Previous private profile missing");
                    Profile privateProfile = store.getOrCreateProfile(PRIVATE_PROFILE);
                    Profile regular = store.getProfile(REGULAR_PROFILE);
                    require(
                            !hasCookie(privateProfile, ORIGIN, "vium_private"),
                            "Private cookie survived restart");
                    require(
                            !hasCookie(privateProfile, OTHER_SITE, "vium_control"),
                            "Other private cookie survived restart");
                    require(
                            regular != null && hasCookie(regular, ORIGIN, "vium_regular"),
                            "Regular cookie missing after restart");
                });
    }

    private void setCookie(Profile profile, String origin, String name) throws Exception {
        CompletableFuture<Boolean> written = new CompletableFuture<>();
        onMain(
                () ->
                        profile.getCookieManager()
                                .setCookie(
                                        origin,
                                        name + "=1; Max-Age=86400; Secure; HttpOnly",
                                        written::complete));
        require(written.get(15, TimeUnit.SECONDS), "Cookie rejected for " + name);
    }

    private static boolean hasCookie(Profile profile, String origin, String name) {
        String cookies = profile.getCookieManager().getCookie(origin);
        return cookies != null && cookies.contains(name + "=1");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private <T> T onMain(Supplier<T> supplier) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        runOnMainSync(
                () -> {
                    try {
                        result.complete(supplier.get());
                    } catch (RuntimeException | AssertionError error) {
                        result.completeExceptionally(error);
                    }
                });
        return result.get(15, TimeUnit.SECONDS);
    }

    private void onMain(Runnable action) throws Exception {
        onMain(
                () -> {
                    action.run();
                    return null;
                });
    }
}

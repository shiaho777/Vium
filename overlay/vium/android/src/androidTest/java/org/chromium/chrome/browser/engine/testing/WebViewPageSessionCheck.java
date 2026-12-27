package org.chromium.chrome.browser.engine.testing;

import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.util.Base64;
import android.view.ActionMode;
import android.view.ContextThemeWrapper;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;

import androidx.core.content.FileProvider;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONObject;

import org.chromium.chrome.browser.engine.NavigationRequest;
import org.chromium.chrome.browser.engine.PageDownloadRequest;
import org.chromium.chrome.browser.engine.PageExternalNavigation;
import org.chromium.chrome.browser.engine.PageFileChooserRequest;
import org.chromium.chrome.browser.engine.PageFileChooserRequest.Mode;
import org.chromium.chrome.browser.engine.PageHistory;
import org.chromium.chrome.browser.engine.PageJavaScriptDialogRequest;
import org.chromium.chrome.browser.engine.PageJavaScriptDialogRequest.Type;
import org.chromium.chrome.browser.engine.PageLinkContextMenu;
import org.chromium.chrome.browser.engine.PageLoadObserver;
import org.chromium.chrome.browser.engine.PagePermissionRequest;
import org.chromium.chrome.browser.engine.PagePermissionRequest.Decision;
import org.chromium.chrome.browser.engine.PagePermissionRequest.Kind;
import org.chromium.chrome.browser.engine.PageSession;
import org.chromium.chrome.browser.engine.PageSession.PageVisibility;
import org.chromium.chrome.browser.engine.PageSessionFactory;
import org.chromium.chrome.browser.engine.PageViewport;
import org.chromium.chrome.browser.engine.PageWindowRequest;
import org.chromium.chrome.browser.engine.PrimaryPageNavigation;
import org.chromium.chrome.browser.engine.SavedPageState;
import org.chromium.chrome.browser.engine.SavedPageStateCodec;
import org.chromium.chrome.browser.engine.webview.WebViewBrowserStartup;
import org.chromium.chrome.browser.engine.webview.WebViewPageSession;
import org.chromium.chrome.browser.engine.webview.WebViewPageStateCodec;
import org.chromium.chrome.browser.engine.webview.WebViewProfileSessions;
import org.chromium.chrome.browser.engine.webview.WebViewSitePermissions;
import org.chromium.components.find_in_page.FindNotificationDetails;
import org.chromium.components.find_in_page.FindSession;
import org.chromium.components.security_state.ConnectionSecurityLevel;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

final class WebViewPageSessionCheck {
    private static final String REGULAR_PROFILE = "vium-session-regular";
    private static final String PRIVATE_PROFILE = "vium-session-private";
    private static final String PERMISSION_PROFILE = "vium-permission-regular";
    private static final String PRIVATE_PERMISSION_PROFILE = "vium-permission-private";
    private static final String NTP = "chrome-native://newtab/";
    private static final String BOOKMARKS = "chrome-native://bookmarks/";
    private static final String NTP_ENTRY_STATE = "feed-scroll-17";
    private static final String MANAGED_REGULAR = "vium-managed-regular-fixture";
    private static final String MANAGED_PRIVATE = "vium-managed-private-fixture";
    private static final String MANAGED_COOKIE = "vium_managed_profile";
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private final Instrumentation mInstrumentation;
    private final WebViewPageStateCodec mCodec = new WebViewPageStateCodec();

    WebViewPageSessionCheck(Instrumentation instrumentation) {
        mInstrumentation = instrumentation;
    }

    void run(boolean afterRestart, boolean namedProfiles, Bundle results) throws Exception {
        if (afterRestart) {
            try (var input = new DataInputStream(file().openRead())) {
                int port = input.readInt();
                SavedPageState decoded = readState(input);
                try (var server = new FixtureServer(port)) {
                    if (supportsManagedPrivateProfiles()) {
                        checkManagedProfileAfterRestart(server);
                        results.putString("webview_managed_profiles_after_restart", "passed");
                    }
                    checkRestored(server, decoded, namedProfiles);
                    checkPermissionSettings(server, namedProfiles, true);
                    try (var browserInput = new DataInputStream(browserPageFile().openRead())) {
                        require(browserInput.readInt() == port, "Browser history fixture changed");
                        checkRestoredBrowserPages(server, readState(browserInput));
                    }
                }
            }
            results.putString("webview_page_session_after_restart", "passed");
            results.putString("webview_permissions_after_restart", "passed");
            results.putString("webview_browser_pages_after_restart", "passed");
            return;
        }

        try (var server = new FixtureServer(0)) {
            checkSecurityState(server);
            results.putString("webview_page_security_state", "passed");
            results.putString("webview_page_certificate", "matching leaf DER passed");
            checkLoadEvents(server);
            checkUnattachedPageDisposal();
            checkColdDeferredNavigation(server);
            results.putString("webview_deferred_cold_launch", "passed");
            checkSupersededPendingPost(server);
            results.putString("webview_superseded_pending_post", "passed");
            checkPageViewportAndThumbnail(server);
            results.putString("webview_page_viewport_and_thumbnail", "passed");
            results.putString("webview_preview_tab_handoff", "passed");
            results.putString("webview_vertical_scroll_events", "passed");
            checkFindInPage(server);
            results.putString("webview_find_in_page", "passed");
            checkJavaScriptDialogs(server);
            results.putString("webview_javascript_dialogs", "passed");
            checkDesktopSite(server);
            results.putString("webview_desktop_site", "passed");
            checkAutoDarkening(server);
            results.putString("webview_auto_darkening", "passed");
            checkThemeColor(server);
            results.putString("webview_theme_color", "passed");
            if (supportsManagedPrivateProfiles()) {
                checkManagedProfileLifecycle(server);
                results.putString("webview_managed_profiles", "passed");
            }
            checkUrlOnlyRestore(server, namedProfiles);
            results.putString("webview_url_only_restore", "passed");
            var browserPages = checkBrowserPages(server);
            writeState(browserPageFile(), server.port(), browserPages);
            checkRestoredBrowserPages(server, browserPages);
            results.putString("webview_browser_pages", "passed");
            checkDownloadRequest(server, results);
            checkPageWindows(server, namedProfiles);
            results.putString(
                    "webview_page_windows",
                    "real child handoff, opener, profile, denial and close passed");
            results.putString("webview_unattached_page_disposal", "passed");
            checkFileChooser(server);
            results.putString(
                    "webview_file_chooser",
                    "single and multiple uploads, capture preference and cancellation passed");
            checkPermissionSettings(server, namedProfiles, false);
            results.putString("webview_permission_settings", "passed");
            results.putString(
                    "webview_media_permission", "real camera and microphone request denied");
            results.putString("webview_page_load_events", "passed");
            results.putString(
                    "webview_primary_navigation",
                    WebViewFeature.isFeatureSupported(WebViewFeature.NAVIGATION_LISTENER)
                            ? "navigation listener passed"
                            : "WebViewClient callbacks passed");
            SavedPageState saved = capture(server, namedProfiles, results);
            writeState(file(), server.port(), saved);
            SavedPageState decoded =
                    mCodec.decode(saved.buffer(), mCodec.getFormat(saved), saved.version());
            require(decoded != null, "Snapshot could not be decoded");
            require(
                    mCodec.decode(
                                    saved.buffer(),
                                    SavedPageStateCodec.CHROMIUM_FORMAT,
                                    saved.version())
                            == null,
                    "Chromium format accepted by WebView codec");
            require(
                    mCodec.decode(saved.buffer(), mCodec.getFormat(saved), saved.version() + 1)
                            == null,
                    "Unknown WebView version accepted");
            ByteBuffer truncated = saved.buffer();
            truncated.limit(truncated.limit() - 1);
            require(
                    mCodec.decode(truncated, mCodec.getFormat(saved), saved.version()) == null,
                    "Truncated WebView state accepted");
            checkRestored(server, decoded, namedProfiles);
            results.putString("webview_page_session_round_trip", "passed");
        }
    }

    void runPaymentRequestCheck(Bundle results) throws Exception {
        var context = mInstrumentation.getTargetContext();
        boolean supported =
                main(
                        () -> {
                            var session =
                                    new WebViewPageSession(
                                            context, null, view -> {}, new PageLoadObserver() {});
                            try {
                                session.setPaymentInstrumentQueriesEnabled(false);
                                session.prepareNewPage(false, false).attach();
                                boolean available = session.supportsPaymentRequest();
                                require(
                                        available
                                                == WebViewFeature.isFeatureSupported(
                                                        WebViewFeature.PAYMENT_REQUEST),
                                        "PaymentRequest feature gate does not match the provider");
                                if (!available) return false;
                                var settings = ((WebView) session.getSurface()).getSettings();
                                require(
                                        WebSettingsCompat.getPaymentRequestEnabled(settings),
                                        "PaymentRequest is disabled on a supporting provider");
                                require(
                                        !WebSettingsCompat.getHasEnrolledInstrumentEnabled(settings),
                                        "The initial profile opt-out was ignored");
                                var next = session.prepareNewPage(false, false);
                                session.setPaymentInstrumentQueriesEnabled(true);
                                require(
                                        WebSettingsCompat.getHasEnrolledInstrumentEnabled(settings),
                                        "The attached page ignored the profile preference change");
                                next.attach();
                                var nextSettings = ((WebView) session.getSurface()).getSettings();
                                require(
                                        WebSettingsCompat.getHasEnrolledInstrumentEnabled(
                                                nextSettings),
                                        "The prepared page ignored the profile preference change");
                                return true;
                            } finally {
                                session.close();
                            }
                        });
        results.putString("webview_payment_request", supported ? "passed" : "unsupported-provider");
    }

    private void checkUnattachedPageDisposal() throws Exception {
        var surfaces = new ArrayList<View>();
        var context = mInstrumentation.getTargetContext();
        main(
                () -> {
                    var session =
                            new WebViewPageSession(
                                    context, null, surfaces::add, new PageLoadObserver() {});
                    var prepared = session.prepareNewPage(false, false);
                    require(!session.hasPage(), "An unadopted page became active");
                    session.close();
                    try {
                        prepared.attach();
                        throw new AssertionError("A disposed page could be attached");
                    } catch (IllegalStateException expected) {
                        require(!session.hasPage(), "A disposed page became active");
                        require(surfaces.isEmpty(), "An unadopted page reached the host");
                    }
                });
    }

    private void checkColdDeferredNavigation(FixtureServer server) throws Exception {
        var session = createSession(null);
        try {
            var initial =
                    new NavigationRequest(
                            server.url("unused"),
                            1,
                            123,
                            null,
                            "field=value".getBytes(StandardCharsets.US_ASCII),
                            true);
            var request = initial.withUrlAndTransition(server.url("form"), 2);
            require(
                    request.inputStartTimestamp == 123
                            && request.transitionType == 2
                            && request.removeExtraHeadersOnCrossOriginRedirect,
                    "Normalizing a new tab request dropped metadata");
            var deferred = main(() -> session.deferNavigation(request));
            main(
                    () -> {
                        require(!session.hasPage(), "Deferring a request allocated a renderer");
                        require(
                                session.canNavigate(request),
                                "Supported deferred POST was rejected");
                        require(
                                !session.canNavigate(
                                        new NavigationRequest(
                                                server.url("guard"),
                                                1,
                                                0,
                                                "X-Protected: private",
                                                null,
                                                true)),
                                "Deferred request would leak headers on a cross-origin redirect");
                        require(
                                !server.receivedFormPost.get(),
                                "POST was sent before the tab loaded");
                    });
            navigate(
                    session,
                    server,
                    "form",
                    () -> {
                        session.prepareNewPage(false, false).attach();
                        session.loadPendingNavigation(deferred);
                    });
            require(server.receivedFormPost.get(), "The deferred request lost its POST body");
            server.receivedFormPost.set(false);
        } finally {
            main(session::close);
        }
    }

    private void checkSupersededPendingPost(FixtureServer server) throws Exception {
        var session = createSession(null);
        try {
            var post =
                    request(server.url("form"), "field=value".getBytes(StandardCharsets.US_ASCII));
            var state = main(() -> session.capturePageState(session.deferNavigation(post)));
            require(state != null, "Pending POST snapshot was not created");
            String url = server.url("first");
            navigate(
                    session,
                    server,
                    "first",
                    () -> {
                        var prepared =
                                session.prepareRestoredPageForNavigation(
                                        state, false, request(url, null));
                        require(prepared != null, "Explicit navigation could not restore the tab");
                        prepared.attach();
                    });
            require(!server.receivedFormPost.get(), "The superseded POST was sent");
            require(
                    main(() -> session.getNavigationHistory().urls().equals(List.of(url))),
                    "The superseded request was added to the history");
        } finally {
            main(session::close);
        }
    }

    private void checkPageViewportAndThumbnail(FixtureServer server) throws Exception {
        var dragDeltas = new ArrayList<Integer>();
        var dragEnds = new ArrayList<Integer>();
        var observer =
                new PageLoadObserver() {
                    @Override
                    public void onPageVerticalScroll(int deltaY) {
                        dragDeltas.add(deltaY);
                    }

                    @Override
                    public void onPageVerticalScrollEnded() {
                        dragEnds.add(dragDeltas.size());
                    }
                };
        var context = mInstrumentation.getTargetContext();
        var activity =
                (FileChooserTestActivity)
                        mInstrumentation.startActivitySync(
                                new Intent(context, FileChooserTestActivity.class)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var session =
                main(
                        () -> {
                            var page =
                                    new WebViewPageSession(
                                            activity, null, activity::attach, observer);
                            page.prepareNewPage(false, false).attach();
                            return page;
                        });
        try {
            await(
                    () -> session.getSurface().getWidth() > 100,
                    "The test activity did not lay out the page");
            var bounds =
                    main(
                            () -> {
                                View view = session.getSurface();
                                var parent = (FrameLayout) view.getParent();
                                parent.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                                parent.setPadding(5, 7, 11, 13);
                                var viewport =
                                        new RectF(
                                                30,
                                                100,
                                                parent.getWidth() - 40,
                                                parent.getHeight() - 80);
                                PageViewport.setBounds(parent, view, viewport);
                                return viewport;
                            });
            await(
                    () -> hasViewport(session.getSurface(), bounds),
                    "The WebView covered the platform browser UI area");
            navigate(
                    session,
                    server,
                    "snapshot",
                    () -> session.navigate(request(server.url("snapshot"), null)));
            var view = (WebView) main(session::getSurface);
            waitForVisualState(view);
            var top = main(() -> session.captureThumbnail(0.5f));
            require(
                    top != null
                            && top.getWidth() == Math.round(bounds.width() / 2)
                            && top.getHeight() == Math.round(bounds.height() / 2),
                    "The captured bitmap did not match its scaled viewport");
            int topColor = top.getPixel(top.getWidth() / 2, top.getHeight() / 2);
            top.recycle();
            require(
                    Color.red(topColor) > 150 && Color.blue(topColor) < 100,
                    "The initial bitmap did not contain the rendered web page");

            var scrolled = new CompletableFuture<String>();
            main(() -> view.evaluateJavascript("window.scrollTo(0, 2200)", scrolled::complete));
            scrolled.get(5, TimeUnit.SECONDS);
            await(() -> view.getScrollY() > 100, "The page did not scroll");
            waitForVisualState(view);
            var bottom = main(() -> session.captureThumbnail(0.5f));
            require(bottom != null, "The scrolled WebView was not captured");
            int bottomColor = bottom.getPixel(bottom.getWidth() / 2, bottom.getHeight() / 2);
            bottom.recycle();
            require(
                    Color.blue(bottomColor) > 150 && Color.red(bottomColor) < 100,
                    "The bitmap did not follow the current scroll position");
            main(
                    () ->
                            require(
                                    dragDeltas.isEmpty() && dragEnds.isEmpty(),
                                    "A script scroll changed the browser controls"));
            checkVerticalScrollEvents(session, view, dragDeltas, dragEnds);
            checkPreviewHandoff(activity, session, view, observer);
            main(
                    () -> {
                        session.setVisibility(PageVisibility.HIDDEN);
                        require(
                                session.captureThumbnail(0.5f) == null,
                                "A hidden page was captured");
                    });
        } finally {
            main(session::close);
            main(activity::finish);
        }
    }

    private void checkPreviewHandoff(
            FileChooserTestActivity activity, WebViewPageSession session, WebView view,
            PageLoadObserver preview) throws Exception {
        evaluate(session, """
                history.pushState({ step: 2 }, '', '#draft');
                window.draft = document.body.appendChild(document.createElement('input'));
                window.draft.value = 'unsent';
                window.scrollTo(0, 420);
                """);
        await(() -> view.getScrollY() > 0 && session.canGoBack()
                        && view.getUrl().endsWith("#draft"),
                "Preview did not reach its draft");
        waitForVisualState(view);
        int scroll = main(view::getScrollY);
        String url = main(view::getUrl);
        var tab = new LoadEvents();
        main(() -> {
            require(session.getPreviewTabFactory(tab) == null, "A different owner took the preview");
            var factory = session.getPreviewTabFactory(preview);
            var adopted = factory.create(activity, activity::attach, tab);
            require(view.getParent() == null, "The preview still owns the view");
            adopted.setWindowContext(activity);
            adopted.prepareNewPage(false, true).attach();
            require(adopted == session && adopted.getSurface() == view, "Preview was replaced");
            require(session.getPreviewTabFactory(preview) == null, "Preview was handed off twice");
            require(tab.finished.size() == 1 && tab.finished.get(0).url().equals(url),
                    "The tab did not adopt the current URL");
        });
        await(view::isAttachedToWindow, "The tab did not attach the preview");
        waitForVisualState(view);
        require(main(view::getScrollY) == scroll, "The tab lost the preview scroll position");
        require("true".equals(evaluate(session,
                        "window.draft?.value === 'unsent' && history.state?.step === 2")),
                "The tab lost JavaScript, form or history state");
        main(() -> {
            require(tab.sequence.isEmpty(), "Promotion triggered another page load");
            session.goBack();
        });
        await(() -> !view.getUrl().endsWith("#draft") && session.canGoForward(),
                "Preview history did not survive promotion");
    }

    private void checkVerticalScrollEvents(
            WebViewPageSession session, WebView view, List<Integer> deltas, List<Integer> ends)
            throws Exception {
        float x = main(() -> view.getWidth() * 0.5f);
        float y = main(() -> view.getHeight() * 0.5f);
        float distance = Math.min(x, y) * 0.6f;
        int initialScroll = main(view::getScrollY);
        long down = SystemClock.uptimeMillis();
        dispatchDragEvent(view, down, MotionEvent.ACTION_DOWN, x, y);
        dispatchDragEvent(view, down, MotionEvent.ACTION_MOVE, x, y + distance / 2);
        dispatchDragEvent(view, down, MotionEvent.ACTION_MOVE, x, y + distance);
        await(
                () -> view.getScrollY() < initialScroll && !deltas.isEmpty(),
                "Dragging toward the top did not change browser controls");
        dispatchDragEvent(view, down, MotionEvent.ACTION_UP, x, y + distance);
        main(
                () -> {
                    require(
                            deltas.stream().allMatch(delta -> delta < 0),
                            "Incorrect upward scroll delta");
                    require(
                            ends.equals(List.of(deltas.size())),
                            "A release did not end the scroll once");
                    deltas.clear();
                    ends.clear();
                });

        down = SystemClock.uptimeMillis();
        dispatchDragEvent(view, down, MotionEvent.ACTION_DOWN, x, y);
        dispatchDragEvent(view, down, MotionEvent.ACTION_MOVE, x + distance, y);
        dispatchDragEvent(view, down, MotionEvent.ACTION_MOVE, x + distance, y - distance);
        dispatchDragEvent(view, down, MotionEvent.ACTION_UP, x + distance, y - distance);
        main(
                () ->
                        require(
                                deltas.isEmpty() && ends.isEmpty(),
                                "A horizontal drag changed the browser controls"));

        down = SystemClock.uptimeMillis();
        dispatchDragEvent(view, down, MotionEvent.ACTION_DOWN, x, y);
        dispatchDragEvent(view, down, MotionEvent.ACTION_MOVE, x, y - distance / 2);
        dispatchDragEvent(view, down, MotionEvent.ACTION_MOVE, x, y - distance);
        await(() -> !deltas.isEmpty(), "Dragging down the page did not change browser controls");
        main(() -> session.setVisibility(PageVisibility.OCCLUDED));
        dispatchDragEvent(view, down, MotionEvent.ACTION_CANCEL, x, y - distance);
        main(
                () -> {
                    require(
                            deltas.stream().allMatch(delta -> delta > 0),
                            "Incorrect downward scroll delta");
                    require(
                            ends.equals(List.of(deltas.size())),
                            "Hiding the view did not end the drag once");
                    session.setVisibility(PageVisibility.VISIBLE);
                    view.scrollTo(0, 0);
                });
        await(() -> view.getScrollY() == 0, "The page did not return to the top");
        down = SystemClock.uptimeMillis();
        dispatchDragEvent(view, down, MotionEvent.ACTION_DOWN, x, y);
        dispatchDragEvent(view, down, MotionEvent.ACTION_MOVE, x, y + distance / 2);
        dispatchDragEvent(view, down, MotionEvent.ACTION_MOVE, x, y + distance);
        dispatchDragEvent(view, down, MotionEvent.ACTION_UP, x, y + distance);
        main(
                () ->
                        require(
                                ends.equals(List.of(deltas.size())),
                                "Dragging past the start of the page generated a scroll delta"));
    }

    private void dispatchDragEvent(WebView view, long down, int action, float x, float y)
            throws Exception {
        main(
                () -> {
                    MotionEvent event =
                            MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
                    try {
                        view.dispatchTouchEvent(event);
                    } finally {
                        event.recycle();
                    }
                });
        SystemClock.sleep(70);
    }

    private void checkAutoDarkening(FixtureServer server) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity =
                (FileChooserTestActivity)
                        mInstrumentation.startActivitySync(
                                new Intent(context, FileChooserTestActivity.class)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var featureEnabled = new AtomicBoolean();
        var blockedHost = new AtomicReference<>("");
        var session =
                main(
                        () -> {
                            var darkContext =
                                    new ContextThemeWrapper(
                                            activity, android.R.style.Theme_Material_NoActionBar);
                            var page =
                                    new WebViewPageSession(
                                            darkContext,
                                            null,
                                            activity::attach,
                                            new PageLoadObserver() {});
                            page.setAutoDarkeningPolicy(
                                    url ->
                                            featureEnabled.get()
                                                    && !blockedHost
                                                            .get()
                                                            .equals(Uri.parse(url).getHost()));
                            page.prepareNewPage(false, false).attach();
                            return page;
                        });
        try {
            require(
                    main(session::supportsAutoDarkening),
                    "WebView did not offer algorithmic darkening");
            String url = server.url("autodark");
            String blockedUrl = url.replace("127.0.0.1", "localhost");
            var view = (WebView) main(session::getSurface);
            navigate(session, server, "autodark", () -> session.navigate(request(url, null)));
            waitForVisualState(view);
            require(
                    isLightPixel(main(() -> getPageCenterPixel(session))),
                    "The page was already darkened");
            var darkMediaQuery = new CompletableFuture<String>();
            main(
                    () ->
                            view.evaluateJavascript(
                                    "matchMedia('(prefers-color-scheme: dark)').matches",
                                    darkMediaQuery::complete));
            require(
                    "true".equals(darkMediaQuery.get(5, TimeUnit.SECONDS)),
                    "The original dark window theme was not passed to the page");
            main(() -> view.evaluateJavascript("document.title='same document';", null));
            await(
                    () -> pageTitle(session).equals("same document"),
                    "Could not mark the original page");
            int initialRequests = server.autoDarkRequests.get();
            main(
                    () -> {
                        featureEnabled.set(true);
                        session.refreshRenderingPreferences();
                    });
            waitForVisualState(view);
            await(
                    () -> isDarkPixel(getPageCenterPixel(session)),
                    "Toggling did not darken rendered pixels");
            require(
                    main(() -> pageTitle(session).equals("same document"))
                            && server.autoDarkRequests.get() == initialRequests,
                    "Applying the setting reloaded the page");
            require(
                    main(() -> WebSettingsCompat.isAlgorithmicDarkeningAllowed(view.getSettings())),
                    "The preference was not applied through the WebView API");

            main(
                    () -> {
                        blockedHost.set("127.0.0.1");
                        session.refreshRenderingPreferences();
                    });
            waitForVisualState(view);
            await(
                    () -> isLightPixel(getPageCenterPixel(session)),
                    "A live site exception did not restore the light page");

            main(
                    () -> {
                        blockedHost.set("localhost");
                        session.navigate(request(blockedUrl, null));
                    });
            await(
                    () ->
                            blockedUrl.equals(session.getLastCommittedPageUrl())
                                    && session.getLoadProgress() == 1f,
                    "Blocked site did not load");
            waitForVisualState(view);
            require(
                    isLightPixel(main(() -> getPageCenterPixel(session))),
                    "The previous site's dark setting leaked");
            main(session::goBack);
            await(
                    () -> url.equals(session.getLastCommittedPageUrl()),
                    "History did not restore the dark site");
            waitForVisualState(view);
            await(
                    () -> isDarkPixel(getPageCenterPixel(session)),
                    "History lost site darkening policy");

            main(
                    () -> {
                        session.setVisibility(PageVisibility.HIDDEN);
                        featureEnabled.set(false);
                        session.setVisibility(PageVisibility.VISIBLE);
                    });
            waitForVisualState(view);
            await(
                    () -> isLightPixel(getPageCenterPixel(session)),
                    "The tab returned with an out-of-date global darkening setting");

            navigate(
                    session,
                    server,
                    "authoreddark",
                    () -> session.navigate(request(server.url("authoreddark"), null)));
            waitForVisualState(view);
            int authoredDark = main(() -> getPageCenterPixel(session));
            require(
                    authoredDark != Color.TRANSPARENT
                            && Color.blue(authoredDark) > Color.red(authoredDark) + 30,
                    "The author's dark theme did not render");
            main(
                    () -> {
                        featureEnabled.set(true);
                        session.refreshRenderingPreferences();
                    });
            waitForVisualState(view);
            require(
                    main(() -> getPageCenterPixel(session)) == authoredDark,
                    "Algorithmic darkening changed the author's dark theme");

            main(
                    () -> {
                        session.detachFromHostWindow();
                        session.setWindowContext(activity);
                        activity.attach(view);
                    });
            waitForVisualState(view);
            await(
                    () -> isLightPixel(getPageCenterPixel(session)),
                    "The page retained the old window's dark theme");
            main(
                    () -> {
                        session.detachFromHostWindow();
                        session.setWindowContext(
                                new ContextThemeWrapper(
                                        activity, android.R.style.Theme_Material_NoActionBar));
                        activity.attach(view);
                    });
            waitForVisualState(view);
            await(
                    () -> getPageCenterPixel(session) == authoredDark,
                    "The page did not adopt the new window's dark theme");
        } finally {
            main(session::close);
            main(activity::finish);
        }
    }

    private void checkThemeColor(FixtureServer server) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity =
                (FileChooserTestActivity)
                        mInstrumentation.startActivitySync(
                                new Intent(context, FileChooserTestActivity.class)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var colors = new ArrayList<Integer>();
        var session =
                main(
                        () -> {
                            var page =
                                    new WebViewPageSession(
                                            activity,
                                            null,
                                            activity::attach,
                                            new PageLoadObserver() {
                                                @Override
                                                public void onPageThemeColorChanged(int color) {
                                                    colors.add(color);
                                                }
                                            });
                            page.prepareNewPage(false, false).attach();
                            return page;
                        });
        int first = Color.rgb(58, 43, 124);
        int updated = Color.argb(32, 12, 34, 56);
        int backgroundUpdate = Color.rgb(74, 195, 143);
        try {
            String url = server.url("theme");
            navigate(session, server, "theme", () -> session.navigate(request(url, null)));
            await(() -> colors.equals(List.of(first)), "Invalid or non-matching theme color won");
            require(
                    main(session::getPageThemeColorForPersistence) == first,
                    "The current color was unavailable for persistence");
            var view = (WebView) main(session::getSurface);
            main(
                    () ->
                            view.evaluateJavascript(
                                    """
history.pushState({}, '', '#updated');
document.getElementById('site-theme').content = 'rgb(12 34 56 / 12.5%)';
""",
                                    null));
            await(
                    () ->
                            (url + "#updated").equals(session.getLastCommittedPageUrl())
                                    && colors.equals(List.of(first, updated)),
                    "Same-document navigation lost live theme color updates");

            var write = new CompletableFuture<String>();
            main(
                    () -> {
                        session.setVisibility(PageVisibility.OCCLUDED);
                        view.evaluateJavascript(
                                "document.getElementById('site-theme').content = '#4ac38f'",
                                write::complete);
                    });
            require(
                    "\"#4ac38f\"".equals(write.get(5, TimeUnit.SECONDS)),
                    "The hidden page's color could not be changed");
            SystemClock.sleep(1000);
            require(
                    main(() -> colors.equals(List.of(first, updated))),
                    "A hidden tab sent a theme color update");
            main(() -> session.setVisibility(PageVisibility.VISIBLE));
            await(
                    () -> colors.equals(List.of(first, updated, backgroundUpdate)),
                    "The shown tab did not refresh its color");

            String plain = server.url("themenone");
            navigate(session, server, "themenone", () -> session.navigate(request(plain, null)));
            await(
                    () ->
                            colors.equals(
                                    List.of(first, updated, backgroundUpdate, Color.TRANSPARENT)),
                    "A new document retained the old color or inherited an iframe's color");
            SystemClock.sleep(1000);
            require(
                    main(session::getPageThemeColorForPersistence) == Color.TRANSPARENT,
                    "The iframe altered the top-level theme color");
            navigate(session, server, "theme", () -> session.navigate(request(url, null)));
            await(
                    () -> session.getPageThemeColorForPersistence() == first,
                    "The themed page did not restore its color");
            main(() -> session.discard(() -> {}));
            require(
                    main(session::getPageThemeColorForPersistence) == first,
                    "Discarding the page lost its persisted color");
        } finally {
            main(session::close);
            main(activity::finish);
        }
    }

    private static int getPageCenterPixel(PageSession session) {
        var bitmap = session.captureThumbnail(0.5f);
        if (bitmap == null) return Color.TRANSPARENT;
        try {
            return bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2);
        } finally {
            bitmap.recycle();
        }
    }

    private static boolean isLightPixel(int pixel) {
        return Color.alpha(pixel) == 255 && Color.red(pixel) > 210 && Color.green(pixel) > 210;
    }

    private static boolean isDarkPixel(int pixel) {
        return Color.alpha(pixel) == 255 && Color.red(pixel) < 80 && Color.green(pixel) < 80;
    }

    private void checkDesktopSite(FixtureServer server) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity =
                (FileChooserTestActivity)
                        mInstrumentation.startActivitySync(
                                new Intent(context, FileChooserTestActivity.class)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var session =
                main(
                        () -> {
                            var page =
                                    new WebViewPageSession(
                                            activity,
                                            null,
                                            activity::attach,
                                            new PageLoadObserver() {});
                            page.prepareNewPage(false, false).attach();
                            return page;
                        });
        try {
            String mobileUrl = server.url("ua");
            String desktopUrl = mobileUrl.replace("127.0.0.1", "localhost");
            var requests = server.desktopSiteRequests;
            var view = (WebView) main(session::getSurface);
            String defaultUa = main(() -> view.getSettings().getUserAgentString());
            boolean defaultWide = main(() -> view.getSettings().getUseWideViewPort());
            boolean defaultOverview = main(() -> view.getSettings().getLoadWithOverviewMode());
            require(
                    main(session::supportsDesktopSite),
                    "The WebView did not offer desktop site mode");
            navigate(session, server, "ua", () -> session.navigate(request(mobileUrl, null)));
            int mobileLayoutWidth = getWebLayoutWidth(view);
            require(
                    requests.get(0).userAgent().equals(defaultUa),
                    "The initial navigation changed the UA");
            String originalPlatform = requests.get(0).platform();
            String originalMobile = requests.get(0).mobile();

            int initialHistorySize = main(() -> view.copyBackForwardList().getSize());
            main(() -> session.setUseDesktopUserAgent(true, true));
            await(
                    () -> requests.size() >= 2 && !session.hasPendingNonNtpNavigation(),
                    "Desktop toggle did not reload");
            checkDesktopRequest(requests.get(1));
            await(() -> session.getLoadProgress() == 1f, "The desktop reload did not finish");
            require(
                    getWebLayoutWidth(view) > mobileLayoutWidth,
                    "Desktop layout width did not grow");
            main(
                    () -> {
                        require(
                                session.isUsingDesktopUserAgent(),
                                "The desktop toggle was not checked");
                        require(
                                view.getSettings().getUseWideViewPort()
                                        && view.getSettings().getLoadWithOverviewMode(),
                                "Desktop mode did not enable the wide layout");
                        require(
                                view.copyBackForwardList().getSize() == initialHistorySize,
                                "The desktop toggle added a history entry");
                    });

            main(() -> session.setUseDesktopUserAgent(false, true));
            await(
                    () -> requests.size() >= 3 && !session.hasPendingNonNtpNavigation(),
                    "Mobile toggle did not reload");
            var restoredMobile = requests.get(2);
            require(
                    restoredMobile.userAgent().equals(defaultUa)
                            && Objects.equals(restoredMobile.platform(), originalPlatform)
                            && Objects.equals(restoredMobile.mobile(), originalMobile),
                    "The mobile toggle did not restore the original request");
            main(
                    () -> {
                        require(
                                !session.isUsingDesktopUserAgent(),
                                "The mobile toggle was still checked");
                        require(
                                view.getSettings().getUseWideViewPort() == defaultWide
                                        && view.getSettings().getLoadWithOverviewMode()
                                                == defaultOverview,
                                "Original viewport settings were lost");
                    });

            main(
                    () -> {
                        session.setDesktopSitePolicy(
                                url -> "localhost".equals(Uri.parse(url).getHost()));
                        session.navigate(request(desktopUrl, null));
                    });
            await(
                    () ->
                            requests.size() >= 4
                                    && desktopUrl.equals(session.getLastCommittedPageUrl())
                                    && session.getLoadProgress() == 1f
                                    && !session.hasPendingNonNtpNavigation(),
                    "The explicit desktop site did not load");
            checkDesktopRequest(requests.get(3));
            require(
                    requests.get(3).host().startsWith("localhost:"),
                    "The desktop site preference was applied to the wrong host");
            waitForVisualState(view);
            main(() -> view.evaluateJavascript("location.href='" + mobileUrl + "';", null));
            try {
                await(
                        () ->
                                requests.size() >= 5
                                        && mobileUrl.equals(session.getLastCommittedPageUrl()),
                        "The renderer's mobile link did not load");
            } catch (AssertionError error) {
                throw new AssertionError(
                        error.getMessage()
                                + " at "
                                + main(session::getLastCommittedPageUrl)
                                + ", desktop mode "
                                + main(session::isUsingDesktopUserAgent)
                                + ", requests "
                                + requests,
                        error);
            }
            require(
                    requests.get(4).host().startsWith("127.0.0.1:")
                            && requests.get(4).userAgent().equals(defaultUa),
                    "The previous site's desktop UA leaked");
            main(session::goBack);
            await(
                    () ->
                            desktopUrl.equals(session.getLastCommittedPageUrl())
                                    && session.isUsingDesktopUserAgent()
                                    && session.getLoadProgress() == 1f,
                    "History did not reapply site preference");
            var snapshot = main(() -> session.capturePageState(null));
            require(snapshot != null, "The desktop page could not be saved");
            main(
                    () -> {
                        session.setUseDesktopUserAgent(false, false);
                        require(
                                !session.isUsingDesktopUserAgent(),
                                "Restore test did not reset the old mode");
                        var restored = session.prepareRestoredPage(snapshot, false, false);
                        require(restored != null, "The desktop page could not be restored");
                        restored.attach();
                        require(
                                session.isUsingDesktopUserAgent(),
                                "Restore did not reapply the desktop site setting");
                    });
        } finally {
            main(session::close);
            main(activity::finish);
        }
    }

    private int getWebLayoutWidth(WebView view) throws Exception {
        waitForVisualState(view);
        var width = new CompletableFuture<String>();
        main(
                () ->
                        view.evaluateJavascript(
                                "String(document.documentElement.clientWidth)", width::complete));
        String value = width.get(5, TimeUnit.SECONDS);
        return Integer.parseInt(value.substring(1, value.length() - 1));
    }

    private static void checkDesktopRequest(DesktopSiteRequest request) {
        require(
                request.userAgent().contains("X11; Linux x86_64")
                        && !request.userAgent().contains("Android")
                        && !request.userAgent().contains(" Mobile"),
                "The request did not send a desktop user agent: " + request);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            require(
                    "?0".equals(request.mobile()) && "\"Linux\"".equals(request.platform()),
                    "The request did not send desktop user agent client hints: " + request);
        }
    }

    private record DesktopSiteRequest(
            String host, String userAgent, String mobile, String platform) {}

    private void checkJavaScriptDialogs(FixtureServer server) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity =
                (FileChooserTestActivity)
                        mInstrumentation.startActivitySync(
                                new Intent(context, FileChooserTestActivity.class)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var requested = new ArrayList<PageJavaScriptDialogRequest>();
        var canceled = new ArrayList<PageJavaScriptDialogRequest>();
        var session =
                main(
                        () -> {
                            var page =
                                    new WebViewPageSession(
                                            activity,
                                            null,
                                            activity::attach,
                                            new PageLoadObserver() {
                                                @Override
                                                public void onPageJavaScriptDialogRequested(
                                                        PageJavaScriptDialogRequest request) {
                                                    requested.add(request);
                                                }

                                                @Override
                                                public void onPageJavaScriptDialogCanceled(
                                                        PageJavaScriptDialogRequest request) {
                                                    canceled.add(request);
                                                }
                                            });
                            page.prepareNewPage(false, false).attach();
                            return page;
                        });
        try {
            String url = server.url("dialog");
            navigate(session, server, "dialog", () -> session.navigate(request(url, null)));
            var view = (WebView) main(session::getSurface);
            main(
                    () ->
                            view.evaluateJavascript(
                                    "alert('hello'); document.title='after alert';", null));
            var alert = awaitJavaScriptDialog(requested, 0, Type.ALERT);
            require(
                    alert.message().equals("hello") && url.equals(alert.requestingUrl()),
                    "Alert lost its message or source page");
            require(
                    main(() -> pageTitle(session).equals("dialog")),
                    "Alert did not pause the page");
            main(() -> alert.respond(null));
            await(() -> pageTitle(session).equals("after alert"), "Alert did not resume the page");

            main(() -> view.evaluateJavascript("document.title=String(confirm('confirm'));", null));
            var confirm = awaitJavaScriptDialog(requested, 1, Type.CONFIRM);
            main(
                    () -> {
                        alert.respond("");
                        confirm.respond("");
                        confirm.respond(null);
                    });
            await(() -> pageTitle(session).equals("true"), "Confirmation did not reach JavaScript");

            main(
                    () ->
                            view.evaluateJavascript(
                                    "document.title='prompt:'+prompt('question','initial');",
                                    null));
            var prompt = awaitJavaScriptDialog(requested, 2, Type.PROMPT);
            require("initial".equals(prompt.initialValue()), "Prompt lost its default input");
            main(() -> prompt.respond(""));
            await(() -> pageTitle(session).equals("prompt:"), "Empty input was treated as cancel");

            main(
                    () ->
                            view.evaluateJavascript(
                                    "document.title='confirm:'+confirm('while switching tabs');",
                                    null));
            var hiddenConfirm = awaitJavaScriptDialog(requested, 3, Type.CONFIRM);
            main(
                    () -> {
                        session.setVisibility(PageVisibility.OCCLUDED);
                        hiddenConfirm.respond("");
                        require(
                                canceled.equals(List.of(hiddenConfirm)),
                                "View hide did not cancel once");
                        session.setVisibility(PageVisibility.VISIBLE);
                    });
            await(() -> pageTitle(session).equals("confirm:false"), "Hidden dialog was accepted");

            main(
                    () -> {
                        session.setVisibility(PageVisibility.OCCLUDED);
                        view.evaluateJavascript(
                                "alert('background'); document.title='background done';", null);
                    });
            await(
                    () -> pageTitle(session).equals("background done"),
                    "Background alert blocked JavaScript");
            main(
                    () -> {
                        require(requested.size() == 4, "A hidden alert was displayed");
                        session.setVisibility(PageVisibility.VISIBLE);
                    });
            var deferredAlert = awaitJavaScriptDialog(requested, 4, Type.ALERT);
            require(
                    "background".equals(deferredAlert.message()),
                    "Deferred alert lost its message");
            main(() -> deferredAlert.respond(""));

            tapFixtureRow(session, 0);
            await(() -> pageTitle(session).equals("edited"), "Could not edit the dialog fixture");
            main(() -> session.reload(true));
            var reload = awaitJavaScriptDialog(requested, 5, Type.BEFORE_RELOAD);
            int cacheMode = main(() -> view.getSettings().getCacheMode());
            require(cacheMode == WebSettings.LOAD_NO_CACHE, "Bypass reload did not set cache mode");
            main(() -> reload.respond(null));
            await(
                    () ->
                            !session.hasPendingNonNtpNavigation()
                                    && view.getSettings().getCacheMode()
                                            != WebSettings.LOAD_NO_CACHE,
                    "Canceled reload left pending navigation or bypass cache");
            require(
                    main(() -> pageTitle(session).equals("edited")),
                    "Canceled reload left the page");

            main(() -> view.evaluateJavascript("location.href='/first';", null));
            var leave = awaitJavaScriptDialog(requested, 6, Type.BEFORE_UNLOAD);
            navigate(session, server, "first", () -> leave.respond(""));
        } finally {
            main(session::close);
            main(activity::finish);
        }
    }

    private PageJavaScriptDialogRequest awaitJavaScriptDialog(
            List<PageJavaScriptDialogRequest> requests, int index, Type kind) throws Exception {
        await(() -> requests.size() > index, "Missing JavaScript dialog " + kind);
        var request = main(() -> requests.get(index));
        require(request.kind() == kind, "Expected " + kind + " but received " + request.kind());
        return request;
    }

    void runFindInPageCheck(Bundle results) throws Exception {
        try (var server = new FixtureServer(0)) {
            checkFindInPage(server);
            results.putString("webview_find_in_page", "passed");
        }
    }

    private void checkFindInPage(FixtureServer server) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity =
                (FileChooserTestActivity)
                        mInstrumentation.startActivitySync(
                                new Intent(context, FileChooserTestActivity.class)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var results = new ArrayList<FindNotificationDetails>();
        var session =
                main(
                        () -> {
                            var page =
                                    new WebViewPageSession(
                                            activity,
                                            null,
                                            activity::attach,
                                            new PageLoadObserver() {
                                                @Override
                                                public void onFindResultAvailable(
                                                        FindNotificationDetails result) {
                                                    results.add(result);
                                                }
                                            });
                            require(!page.supportsFindInPage(), "An unattached page accepted find");
                            page.prepareNewPage(false, false).attach();
                            return page;
                        });
        try {
            navigate(
                    session,
                    server,
                    "find",
                    () -> session.navigate(request(server.url("find"), null)));
            WebView view = (WebView) main(session::getSurface);
            waitForVisualState(view);
            FindSession find =
                    main(
                            () -> {
                                require(session.supportsFindInPage(), "Find was unavailable");
                                return session.openFindSession();
                            });
            require(find != null, "Find session did not open");

            main(() -> find.startFinding("bRoWsEr-FiNd-ToKeN", true));
            awaitFindResult(results, "initial search", 1, 3);
            main(() -> find.startFinding("bRoWsEr-FiNd-ToKeN", true));
            awaitFindResult(results, "next match", 2, 3);
            await(() -> view.getScrollY() > 0, "WebView did not scroll to the offscreen match");
            main(() -> find.startFinding("bRoWsEr-FiNd-ToKeN", false));
            awaitFindResult(results, "previous match", 1, 3);
            main(() -> find.startFinding("bRoWsEr-FiNd-ToKeN", false));
            awaitFindResult(results, "reverse wrap", 3, 3);

            main(
                    () -> {
                        find.startFinding("browser", true);
                        find.startFinding("missing-query", true);
                    });
            awaitFindResult(results, "superseding query", -1, 0);

            main(
                    () -> {
                        find.stopFinding(true);
                        require(
                                find.getPreviousFindText().isEmpty(),
                                "A cleared query was retained");
                        find.startFinding("browser-find-token", false);
                    });
            awaitFindResult(results, "reverse initial search from the last match", 2, 3);

            var replacement =
                    main(
                            () -> {
                                find.stopFinding(false);
                                find.destroy();
                                FindSession next = session.openFindSession();
                                require(next != null, "Find failed to reopen");
                                require(
                                        next.getPreviousFindText().equals("browser-find-token"),
                                        "Find lost the previous query when closed");
                                find.startFinding("missing-query", true);
                                next.startFinding("browser-find-token", true);
                                return next;
                            });
            awaitFindResult(results, "reopened search", null, 3);

            navigate(
                    session,
                    server,
                    "first",
                    () -> session.navigate(request(server.url("first"), null)));
            main(
                    () -> {
                        results.clear();
                        replacement.startFinding("first", true);
                    });
            SystemClock.sleep(250);
            main(
                    () -> {
                        require(
                                results.isEmpty(),
                                "The previous document's search still accepted commands");
                        FindSession next = session.openFindSession();
                        require(next != null, "Find did not bind to the new document");
                        next.startFinding("browser-find-token", true);
                    });
            awaitFindResult(results, "new document", -1, 0);
        } finally {
            main(session::close);
            main(activity::finish);
        }
    }

    private void awaitFindResult(
            List<FindNotificationDetails> results, String action, Integer ordinal, int count)
            throws Exception {
        try {
            await(
                    () -> {
                        if (results.isEmpty()) return false;
                        var result = results.get(results.size() - 1);
                        return result.finalUpdate
                                && result.rendererSelectionRect.isEmpty()
                                && (ordinal == null
                                        ? result.activeMatchOrdinal > 0
                                        : result.activeMatchOrdinal == ordinal)
                                && result.numberOfMatches == count;
                    },
                    "Expected " + action + " to produce match " + ordinal + " of " + count);
        } catch (AssertionError error) {
            var actual =
                    main(
                            () ->
                                    results.stream()
                                            .map(
                                                    result ->
                                                            result.activeMatchOrdinal
                                                                    + "/"
                                                                    + result.numberOfMatches
                                                                    + "/"
                                                                    + result.finalUpdate)
                                            .toList());
            throw new AssertionError(error.getMessage() + ", actual updates " + actual, error);
        }
        main(results::clear);
    }

    private static boolean hasViewport(View view, RectF viewport) {
        return view.getLeft() == Math.round(viewport.left)
                && view.getTop() == Math.round(viewport.top)
                && view.getRight() == Math.round(viewport.right)
                && view.getBottom() == Math.round(viewport.bottom);
    }

    private void waitForVisualState(WebView view) throws Exception {
        var ready = new CompletableFuture<Long>();
        main(
                () ->
                        view.postVisualStateCallback(
                                0,
                                new WebView.VisualStateCallback() {
                                    @Override
                                    public void onComplete(long requestId) {
                                        ready.complete(requestId);
                                    }
                                }));
        ready.get(10, TimeUnit.SECONDS);
    }

    private void checkPageWindows(FixtureServer server, boolean namedProfiles) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity =
                (FileChooserTestActivity)
                        mInstrumentation.startActivitySync(
                                new Intent(context, FileChooserTestActivity.class)
                                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var windows = new PageWindowHost(activity);
        boolean managedPrivate = supportsManagedPrivateProfiles();
        var opener =
                main(
                        () -> {
                            if (managedPrivate) {
                                return (WebViewPageSession)
                                        new WebViewBrowserStartup(context, Runnable::run)
                                                .getProfilePageSessions()
                                                .getFactory(null, "vium-popup-otr")
                                                .create(activity, activity::attach, windows);
                            }
                            return new WebViewPageSession(
                                    activity,
                                    namedProfiles ? "vium-window-profile" : null,
                                    activity::attach,
                                    windows);
                        });
        windows.opener = opener;
        try {
            await(activity::hasWindowFocus, "Window fixture has no foreground activity");
            navigate(
                    opener,
                    server,
                    "opener",
                    () -> {
                        opener.prepareNewPage(false, false).attach();
                        opener.navigate(request(server.url("opener"), null));
                    });
            main(() -> require(windows.requestCount == 0, "An automatic popup reached the host"));

            tapFixtureRow(opener, 0);
            await(
                    () -> windows.requestCount == 1 && !windows.child.hasPage(),
                    "Rejected child session did not get disposed");
            main(
                    () -> {
                        require(
                                opener.getPageTitle().equals("opener"),
                                "A denied popup replaced the opener");
                        require(
                                opener.getSurface().getParent() != null,
                                "A denied popup detached the opener");
                        require(windows.handoffs.equals(List.of(false)), "Rejected handoff result");
                        windows.accept = true;
                    });

            tapFixtureRow(opener, 1);
            await(
                    () -> windows.requestCount == 2 && windows.child.hasPage(),
                    "User-created window did not reach the host");
            await(
                    () -> "popupchild:linked:cookie".equals(windows.child.getPageTitle()),
                    "Child lost its opener, document or profile cookie");
            await(
                    () -> "opener-linked".equals(opener.getPageTitle()),
                    "Child could not communicate with its opener");
            main(
                    () -> {
                        try {
                            windows.lastRequest
                                    .sessionFactory()
                                    .create(activity, view -> {}, windows);
                            throw new AssertionError(
                                    "Window request created another session after completion");
                        } catch (IllegalStateException expected) {
                            require(
                                    windows.child.hasPage(),
                                    "Duplicate creation invalidated the child");
                        }
                        require(
                                windows.handoffs.equals(List.of(false, true)),
                                "Accepted handoff result");
                        ((WebView) windows.child.getSurface())
                                .evaluateJavascript("window.close()", null);
                    });
            await(
                    () -> windows.closeCount == 1 && !windows.child.hasPage(),
                    "Scripted close did not release the child");
            main(
                    () ->
                            require(
                                    opener.getSurface().getParent() != null,
                                    "Closing a child detached the opener"));

            tapFixtureRow(opener, 0);
            await(
                    () -> windows.requestCount == 3 && windows.child.hasPage(),
                    "Target blank did not open a child session");
            await(
                    () -> "popupchild:none:cookie".equals(windows.child.getPageTitle()),
                    "A noopener child gained access to the opener or lost its profile");
            main(
                    () ->
                            require(
                                    windows.handoffs.equals(List.of(false, true, true)),
                                    "Target blank handoff result"));
            require(!server.receivedAutomaticPopup.get(), "An automatic popup reached the server");
            if (managedPrivate) {
                String openerProfile = main(() -> managedProfileOf(opener).getName());
                require(
                        main(() -> managedProfileOf(windows.child).getName()).equals(openerProfile),
                        "A popup acquired a different private profile");
                main(opener::close);
                require(
                        evaluate(windows.child, "document.cookie.includes('popup_scope=opener')")
                                .equals("true"),
                        "Closing the opener cleared data still owned by its child");
            }
        } finally {
            main(
                    () -> {
                        if (windows.child != null) windows.child.close();
                        opener.close();
                        activity.finish();
                    });
        }
    }

    private boolean supportsManagedPrivateProfiles() throws Exception {
        return main(WebViewProfileSessions::supportsPrivateProfiles);
    }

    void runPageKeyboardCheck(Bundle results) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity =
                (FileChooserTestActivity)
                        mInstrumentation.startActivitySync(
                                new Intent(context, FileChooserTestActivity.class)
                                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var beforePage = new CopyOnWriteArrayList<Integer>();
        var afterPage = new CopyOnWriteArrayList<Integer>();
        var observer =
                new PageLoadObserver() {
                    @Override
                    public boolean onPageKeyEvent(KeyEvent event) {
                        if (event.getAction() == KeyEvent.ACTION_DOWN) {
                            beforePage.add(event.getKeyCode());
                        }
                        return event.getKeyCode() == KeyEvent.KEYCODE_F8;
                    }

                    @Override
                    public boolean onPageUnhandledKeyEvent(KeyEvent event) {
                        if (event.getAction() == KeyEvent.ACTION_DOWN) {
                            afterPage.add(event.getKeyCode());
                        }
                        return event.getKeyCode() == KeyEvent.KEYCODE_F10;
                    }
                };
        var session =
                main(() -> new WebViewPageSession(activity, null, activity::attach, observer));
        try (var server = new FixtureServer(0)) {
            await(() -> activity.hasWindowFocus(), "Keyboard fixture has no foreground window");
            navigate(
                    session,
                    server,
                    "plain",
                    () -> {
                        session.prepareNewPage(false, false).attach();
                        session.navigate(request(server.url("plain"), null));
                    });
            main(() -> require(session.getSurface().requestFocus(), "WebView cannot receive keys"));
            evaluate(
                    session,
                    """
                    window.receivedKeys = [];
                    window.addEventListener('keydown', event => {
                        window.receivedKeys.push(event.key);
                        if (event.key === 'F9') event.preventDefault();
                    });
                    """);
            mInstrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_F8);
            mInstrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_F9);
            mInstrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_F10);
            await(
                    () -> afterPage.contains(KeyEvent.KEYCODE_F10),
                    "The key declined by the page never reached the browser");
            require(
                    beforePage.equals(
                            List.of(KeyEvent.KEYCODE_F8, KeyEvent.KEYCODE_F9, KeyEvent.KEYCODE_F10)),
                    "WebView changed the browser's first chance at each key: " + beforePage);
            require(
                    afterPage.equals(List.of(KeyEvent.KEYCODE_F10)),
                    "The browser received a key that was already consumed: " + afterPage);
            require(
                    "[\"F9\",\"F10\"]".equals(evaluate(session, "window.receivedKeys")),
                    "The web page received the reserved key or missed another key");
        } finally {
            main(session::close);
            main(activity::finish);
        }
        results.putString("webview_page_keyboard", "passed");
    }

    void runPageZoomCheck(Bundle results) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity =
                (FileChooserTestActivity)
                        mInstrumentation.startActivitySync(
                                new Intent(context, FileChooserTestActivity.class)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try (var server = new FixtureServer(0)) {
            var session =
                    main(
                            () ->
                                    new WebViewPageSession(
                                            activity,
                                            null,
                                            activity::attach,
                                            new PageLoadObserver() {}));
            var levels = new HashMap<String, Double>();
            try {
                main(
                        () -> {
                            session.setPageZoomPolicy(host -> levels.getOrDefault(host, 1.0));
                            session.prepareNewPage(false, false).attach();
                        });
                String url = server.url("zoom");
                navigate(session, server, "zoom", () -> session.navigate(request(url, null)));
                require("127.0.0.1".equals(main(session::getPageZoomHost)), "Wrong zoom host");
                int originalWidth = getRenderedZoomWidth(session);
                require(originalWidth > 30, "The test box was not rendered");
                main(
                        () -> {
                            levels.put("127.0.0.1", 2.0);
                            session.refreshPageZoom();
                        });
                checkZoomLayout(session, originalWidth * 2);
                main(
                        () -> {
                            levels.put("127.0.0.1", 1.0);
                            session.refreshPageZoom();
                        });
                checkZoomLayout(session, originalWidth);
                require(
                        "\"1.25\"".equals(evaluate(session, "document.documentElement.style.zoom")),
                        "Reset removed authored page zoom");

                String otherHost = url.replace("127.0.0.1", "localhost");
                main(
                        () -> {
                            levels.put("127.0.0.1", 1.5);
                            session.refreshPageZoom();
                            session.navigate(request(otherHost, null));
                        });
                await(
                        () ->
                                otherHost.equals(session.getLastCommittedPageUrl())
                                        && !session.hasPendingNonNtpNavigation(),
                        "Navigation to the second zoom host did not finish");
                require("localhost".equals(main(session::getPageZoomHost)), "Wrong second host");
                checkZoomLayout(session, originalWidth);
                navigate(session, server, "zoom", session::goBack);
                checkZoomLayout(session, originalWidth * 1.5);
            } finally {
                main(session::close);
            }
        } finally {
            main(activity::finish);
        }
        results.putString("webview_page_zoom", "passed");
    }

    void runExternalNavigationCheck(Bundle results) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity = (FileChooserTestActivity) mInstrumentation.startActivitySync(
                new Intent(context, FileChooserTestActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try (var server = new FixtureServer(0)) {
            var menus = new CopyOnWriteArrayList<PageLinkContextMenu>();
            var session = main(() -> new WebViewPageSession(
                    activity, null, activity::attach, new PageLoadObserver() {
                        @Override
                        public void onPageLinkContextMenuRequested(PageLinkContextMenu menu) {
                            menus.add(menu);
                        }
                    }));
            var requests = new CopyOnWriteArrayList<PageExternalNavigation>();
            String scheme = "vium-navigation-test://";
            String source = server.url("externalnavigation");
            try {
                main(() -> {
                    session.setExternalNavigationInterceptor(request -> {
                        requests.add(request);
                        return request.url().startsWith(scheme);
                    });
                    session.prepareNewPage(false, false).attach();
                });
                navigate(session, server, "externalnavigation", () -> session.navigate(request(source, null)));
                evaluate(session, "location.assign('vium-navigation-test://unprompted')");
                var unprompted = awaitExternalNavigation(requests, scheme + "unprompted");
                require(!unprompted.hasUserGesture() && unprompted.browserTransition() == null,
                        "Unprompted navigation gained user or browser attribution");
                evaluate(session, "document.getElementById('subframe').src='vium-navigation-test://subframe'");
                tapFixtureRow(session, 0);
                var link = awaitExternalNavigation(requests, server.url("externalredirect"));
                var redirect = awaitExternalNavigation(requests, scheme + "redirect");
                require(link.hasUserGesture() && redirect.redirect(),
                        "A tapped link or server redirect lost its provider attribution");
                require(link.navigationChainId() == redirect.navigationChainId(),
                        "Server redirect left the navigation chain started by the link");
                require(source.equals(main(session::getLastCommittedPageUrl)),
                        "An intercepted redirect displaced the committed page");

                main(() -> session.navigate(new NavigationRequest(
                        server.url("browserexternalredirect"), 7, 0, null, null, false)));
                var browserRedirect = awaitExternalNavigation(requests, scheme + "browser-redirect");
                require(browserRedirect.redirect() && Integer.valueOf(7).equals(browserRedirect.browserTransition()),
                        "Browser-initiated redirect lost its transition");
                require(browserRedirect.navigationChainId() != redirect.navigationChainId(),
                        "Browser navigation inherited a preceding page gesture chain");

                tapFixtureRow(session, 1);
                var direct = awaitExternalNavigation(requests, scheme + "direct");
                require(direct.hasUserGesture() && !direct.redirect(), "Direct app link lost its tap");
                require(requests.stream().noneMatch(request -> request.url().equals(scheme + "subframe")),
                        "Subframe reached the browser's external navigation handler");
                pressFixtureRow(session, 2, ViewConfiguration.getLongPressTimeout() + 150);
                await(() -> menus.size() == 1, "Telephone link did not reach the context menu");
                require(menus.getFirst().linkUrl().equals("tel:+15550123"),
                        "Context menu changed the telephone target");
                pressFixtureRow(session, 3, ViewConfiguration.getLongPressTimeout() + 150);
                await(() -> menus.size() == 2, "Email link did not reach the context menu");
                require(menus.getLast().linkUrl().equals("mailto:fixture@example.test"),
                        "Context menu changed the email target");
            } finally {
                main(session::close);
            }
        } finally {
            main(activity::finish);
        }
        results.putString("webview_external_navigation", "passed");
    }

    void runOpaqueAppNavigationCheck(Bundle results) throws Exception {
        try (var server = new FixtureServer(0)) {
            var session = createSession(null);
            var restored = createSession(null);
            try {
                navigate(session, server, "first", () -> {
                    session.prepareNewPage(false, false).attach();
                    session.navigate(request(server.url("first"), null));
                });
                String cookies = evaluate(session, """
                        document.cookie = 'opaque_fixture_strict=present; SameSite=Strict; Path=/';
                        document.cookie = 'opaque_fixture_lax=present; SameSite=Lax; Path=/';
                        document.cookie
                        """);
                require(cookies.contains("opaque_fixture_strict=present")
                                && cookies.contains("opaque_fixture_lax=present"),
                        "The cookie fixture could not seed the control cookies");
                String target = server.url("opaqueapp");
                var request = new NavigationRequest(target, 0, 0, null, null, false, true);
                var state = main(() -> restored.capturePageState(restored.deferNavigation(request)));
                require(state != null, "The opaque app request could not be saved");
                var decoded = mCodec.decode(state.buffer(), state.format(), state.version());
                require(decoded != null, "The opaque app request could not be decoded");
                navigate(restored, server, "opaqueapp", () -> {
                    var prepared = restored.prepareRestoredPage(decoded, false, false);
                    require(prepared != null, "The opaque app request could not be restored");
                    prepared.attach();
                });
                String sent = server.opaqueAppCookies.get();
                require(sent != null && sent.contains("opaque_fixture_lax=present")
                                && !sent.contains("opaque_fixture_strict=present"),
                        "The provider did not preserve the opaque app cookie context: " + sent);
                require(server.opaqueAppReferrer.get() == null,
                        "The provider sent a referrer for the opaque app request");
                require(main(restored::getNavigationHistory).urls().equals(List.of(target)),
                        "The opaque navigation document appeared in tab history");
            } finally {
                main(restored::close);
                main(session::close);
            }
        }
        results.putString("webview_opaque_app_navigation", "passed");
    }

    void runPageActionModeCheck(Bundle results) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity = (FileChooserTestActivity) mInstrumentation.startActivitySync(
                new Intent(context, FileChooserTestActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var session = main(() -> {
            var page = new WebViewPageSession(activity, null, activity::attach, new PageLoadObserver() {});
            page.prepareNewPage(false, false).attach();
            return page;
        });
        try {
            await(activity::hasWindowFocus, "The test WebView window did not receive focus");
            var destroyed = new CountDownLatch(1);
            var mode = main(() -> session.getSurface().startActionMode(new ActionMode.Callback2() {
                @Override
                public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                    menu.add("Selection action");
                    return true;
                }

                @Override
                public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                    return false;
                }

                @Override
                public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                    return false;
                }

                @Override
                public void onDestroyActionMode(ActionMode mode) {
                    destroyed.countDown();
                }
            }, ActionMode.TYPE_FLOATING));
            require(mode != null, "The WebView could not start an Android floating action mode");
            main(session::clearSelection);
            require(destroyed.await(5, TimeUnit.SECONDS), "The WebView retained its action mode");
            main(session::clearSelection);
            results.putString("webview_action_mode_cleanup", "passed");
        } finally {
            main(session::close);
            main(activity::finish);
        }
    }

    void runReaderPresentationCheck(Bundle results) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity = (FileChooserTestActivity) mInstrumentation.startActivitySync(
                new Intent(context, FileChooserTestActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try (var server = new FixtureServer(0)) {
            var session = main(() -> new WebViewPageSession(
                    activity, null, activity::attach, new PageLoadObserver() {}));
            try {
                main(() -> session.prepareNewPage(false, false).attach());
                String url = server.url("first");
                navigate(session, server, "first", () -> session.navigate(request(url, null)));
                var original = main(session::getSurface);
                var wrongDocument = new CompletableFuture<String>();
                main(() -> session.evaluateReaderScript(server.url("second"), "document.title",
                        wrongDocument::complete));
                require(wrongDocument.get(5, TimeUnit.SECONDS) == null,
                        "Extraction ran for an unmatched document");
                var extracted = new CompletableFuture<String>();
                main(() -> session.evaluateReaderScript(url, "document.title", extracted::complete));
                require("\"first\"".equals(extracted.get(5, TimeUnit.SECONDS)),
                        "Extraction did not use the committed page");
                var shown = new AtomicBoolean();
                var closed = new AtomicBoolean();
                var scale = new AtomicReference<Float>();
                String shell = "<!doctype html><title>Reader shell</title><article></article>";
                require(main(() -> session.openReaderPage(
                        url, shell,
                        "document.querySelector('article').textContent='Reader article';"
                                + "document.title='Reader article';",
                        scale::set, () -> shown.set(true), () -> closed.set(true))),
                        "The reader presentation refused a committed page");
                await(() -> shown.get() && session.isShowingReaderPage(), "The reader page did not show");
                var reader = (WebView) main(session::getSurface);
                require(reader != original && "Reader article".equals(main(reader::getTitle)),
                        "The article did not render in a distinct WebView");
                require(url.equals(main(session::getLastCommittedPageUrl)),
                        "The reader replaced the source's browser URL");
                main(() -> session.updateReaderPage(
                        "const scaleImage = new Image(); document.body.appendChild(scaleImage);"
                                + "scaleImage.src='/savefontscaling/1.25';"));
                await(() -> Float.valueOf(1.25f).equals(scale.get()),
                        "The pinned reader's font-scaling request did not reach preferences");
                require(main(session::canGoBack), "The reader page did not support browser Back");
                main(session::goBack);
                require(closed.get() && main(session::getSurface) == original,
                        "Browser Back did not restore the original WebView");
                require(!main(session::isShowingReaderPage) && !main(session::canGoBack),
                        "The reader left a synthetic history entry in the tab");
            } finally {
                main(session::close);
            }
        } finally {
            main(activity::finish);
        }
        results.putString("webview_reader_presentation", "passed");
    }

    void runPageFullscreenCheck(Bundle results) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity = (FileChooserTestActivity) mInstrumentation.startActivitySync(
                new Intent(context, FileChooserTestActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try (var server = new FixtureServer(0)) {
            var accept = new AtomicBoolean(true);
            var requests = new AtomicInteger();
            var exits = new AtomicInteger();
            var overlay = new AtomicReference<View>();
            var session = main(() -> new WebViewPageSession(
                    activity, null, activity::attach, new PageLoadObserver() {
                        @Override
                        public boolean onPageFullscreenRequested(View view) {
                            requests.incrementAndGet();
                            if (!accept.get()) return false;
                            require(overlay.compareAndSet(null, view), "Existing fullscreen view");
                            ViewGroup root = activity.findViewById(android.R.id.content);
                            root.addView(view, ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT);
                            return true;
                        }

                        @Override
                        public void onPageFullscreenExited(View view) {
                            require(overlay.compareAndSet(view, null), "Unexpected fullscreen view");
                            ((ViewGroup) view.getParent()).removeView(view);
                            exits.incrementAndGet();
                        }
                    }));
            try {
                main(() -> session.prepareNewPage(false, false).attach());
                navigate(session, server, "fullscreen",
                        () -> session.navigate(request(server.url("fullscreen"), null)));
                tapFixtureRow(session, 0);
                await(() -> overlay.get() != null && overlay.get().isAttachedToWindow(),
                        "The provider did not attach a fullscreen view");
                require(main(() -> session.getPageFullscreenSurface() == session.getSurface()),
                        "The page surface stopped owning the fullscreen session");
                awaitFullscreenElement(session, true);
                evaluate(session, "document.exitFullscreen(); void 0");
                await(() -> exits.get() == 1 && overlay.get() == null,
                        "Page exit left the fullscreen view mounted");
                awaitFullscreenElement(session, false);

                tapFixtureRow(session, 0);
                await(() -> overlay.get() != null, "The page could not re-enter fullscreen");
                awaitFullscreenElement(session, true);
                require(main(session::exitPageFullscreen), "Browser exit missed the active view");
                await(() -> exits.get() == 2 && overlay.get() == null,
                        "Browser exit left the fullscreen view mounted");
                awaitFullscreenElement(session, false);

                try (var secondOrigin = new FixtureServer(0)) {
                    navigate(session, secondOrigin, "fullscreen", () ->
                            session.navigate(request(secondOrigin.url("fullscreen"), null)));
                    main(() -> session.getSurface().requestFocus());
                    tapFixtureRow(session, 0);
                    try {
                        await(() -> overlay.get() != null, "The second site could not enter fullscreen");
                    } catch (AssertionError failure) {
                        throw new AssertionError(
                                failure.getMessage() + " " + evaluate(session, "window.fullscreenResult"),
                                failure);
                    }
                    awaitFullscreenElement(session, true);
                    main(() -> session.setVisibility(PageVisibility.HIDDEN));
                    await(() -> exits.get() == 3 && overlay.get() == null,
                            "Hiding the tab left the fullscreen view mounted");
                }

                main(() -> session.setVisibility(PageVisibility.VISIBLE));
                navigate(session, server, "fullscreen",
                        () -> session.navigate(request(server.url("fullscreen"), null)));
                accept.set(false);
                tapFixtureRow(session, 0);
                await(() -> requests.get() == 4, "The rejected request never reached the host");
                require(!main(session::exitPageFullscreen) && exits.get() == 3,
                        "The rejected request created an active fullscreen view");
            } finally {
                main(session::close);
            }
        } finally {
            main(activity::finish);
        }
        results.putString("webview_page_fullscreen", "passed");
    }

    void runServiceWorkerCheck(Bundle results) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var activity = (FileChooserTestActivity) mInstrumentation.startActivitySync(
                new Intent(context, FileChooserTestActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try (var server = new FixtureServer(0)) {
            var session = main(() -> new WebViewPageSession(
                    activity, null, activity::attach, new PageLoadObserver() {}));
            try {
                main(() -> session.prepareNewPage(false, false).attach());
                navigate(session, server, "service-worker/index", () ->
                        session.navigate(request(server.url("service-worker/index"), null)));
                long deadline = SystemClock.elapsedRealtime() + 15_000;
                JSONObject probe;
                do {
                    probe = new JSONObject(evaluate(session, "window.workerProbe"));
                    if (probe.optBoolean("complete")) break;
                    SystemClock.sleep(50);
                } while (SystemClock.elapsedRealtime() < deadline);
                require(probe.optBoolean("complete"), "Service worker probe did not finish: " + probe);
                require("served by worker".equals(probe.optString("fetch")),
                        "Service worker did not activate and handle a request: " + probe);
                results.putString("webview_service_worker_fetch", "passed");
                results.putString("webview_one_shot_sync_registration", probe.getString("sync"));
                results.putString("webview_periodic_sync_registration", probe.getString("periodic"));
                if ("registered".equals(probe.getString("sync"))) {
                    long eventDeadline = SystemClock.elapsedRealtime() + 3_000;
                    boolean delivered;
                    do {
                        delivered = "true".equals(evaluate(session, "window.workerProbe.syncEvent"));
                        if (delivered) break;
                        SystemClock.sleep(50);
                    } while (SystemClock.elapsedRealtime() < eventDeadline);
                    results.putString("webview_one_shot_sync_event",
                            delivered ? "delivered" : "not observed within three seconds");
                }
                evaluate(session, "void navigator.serviceWorker.ready.then(worker => worker.unregister())");
            } finally {
                main(session::close);
            }
        } finally {
            main(activity::finish);
        }
    }

    void runPageDuplicateCheck(Bundle results) throws Exception {
        try (var server = new FixtureServer(0)) {
            var source = createSession(null);
            var duplicate = createSession(null);
            try {
                main(() -> source.prepareNewPage(false, false).attach());
                navigate(source, server, "first", () ->
                        source.navigate(request(server.url("first"), null)));
                navigate(source, server, "second", () ->
                        source.navigate(request(server.url("second"), null)));
                navigate(source, server, "third", () ->
                        source.navigate(request(server.url("third"), null)));
                navigate(source, server, "second", source::goBack);
                var originalHistory = main(source::getNavigationHistory);
                main(() -> {
                    duplicate.prepareNewPage(false, false).attach();
                    var state = source.capturePageState(null);
                    require(state != null, "The source lost its page state");
                    var prepared = duplicate.prepareRestoredPage(state, false, false);
                    require(prepared != null, "The duplicate refused the saved page state");
                    prepared.attach();
                    require(originalHistory.equals(duplicate.getNavigationHistory()),
                            "The duplicate changed the history or selected entry");
                });
                navigate(duplicate, server, "third", duplicate::goForward);
                navigate(duplicate, server, "first", () -> duplicate.goToNavigationIndex(0));
                require(originalHistory.equals(main(source::getNavigationHistory)),
                        "Navigating the duplicate changed the source");
            } finally {
                main(duplicate::close);
                main(source::close);
            }
        }
        results.putString("webview_page_duplicate", "passed");
    }

    void runSiteSoundCheck(Bundle results) throws Exception {
        if (!main(() -> WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO))) {
            results.putString("webview_site_sound", "provider API unavailable");
            return;
        }
        var settings = WebViewSitePermissions.inMemory(null);
        var observer = new PageLoadObserver() {};
        try (var server = new FixtureServer(0);
                var secondOrigin = new FixtureServer(0)) {
            var first = createSession(null, observer, settings);
            var second = createSession(null, observer, settings);
            var isolated = createSession(null);
            try {
                String firstUrl = server.url("first");
                main(() -> {
                    first.prepareNewPage(false, false).attach();
                    second.prepareNewPage(false, false).attach();
                    isolated.prepareNewPage(false, false).attach();
                });
                navigate(first, server, "first", () -> first.navigate(request(firstUrl, null)));
                navigate(second, server, "first", () -> second.navigate(request(firstUrl, null)));
                navigate(isolated, server, "first", () -> isolated.navigate(request(firstUrl, null)));
                main(() -> first.setSiteAudioMuted(firstUrl, true));
                require(main(first::isAudioMuted) && main(second::isAudioMuted),
                        "The site rule did not mute both matching tabs");
                require(!main(isolated::isAudioMuted), "The sound rule crossed a profile boundary");
                navigate(second, secondOrigin, "first", () ->
                        second.navigate(request(secondOrigin.url("first"), null)));
                require(!main(second::isAudioMuted), "The mute followed a different origin");
                navigate(second, server, "first", second::goBack);
                require(main(second::isAudioMuted), "Back did not restore the original sound rule");
                main(() -> first.setSiteAudioMuted(firstUrl, false));
                require(!main(first::isAudioMuted) && !main(second::isAudioMuted),
                        "Removing the exception did not restore audio");
                require(settings.getRules(Kind.SOUND).isEmpty(),
                        "Matching the default left a redundant exception");
                main(() -> settings.setEnabled(Kind.SOUND, false));
                require(main(first::isAudioMuted), "Blocking sound did not update an open site");
                main(() -> first.setSiteAudioMuted(firstUrl, false));
                require(!main(first::isAudioMuted), "A site could not override the default block");
                main(() -> {
                    settings.setDecision("[*.]example.test", "[*.]example.test", Kind.SOUND,
                            Decision.BLOCK);
                    String subdomain = "http://video.example.test/media";
                    require(settings.getDecision(subdomain, subdomain, Kind.SOUND) == Decision.BLOCK,
                            "Domain sound exception did not match a nonsecure subdomain");
                    settings.setDecision(subdomain, subdomain, Kind.SOUND, Decision.ALLOW);
                    require(settings.getDecision(subdomain, subdomain, Kind.SOUND) == Decision.ALLOW,
                            "Exact origin did not take precedence over the domain sound exception");
                });
            } finally {
                main(isolated::close);
                main(second::close);
                main(first::close);
            }
        }
        results.putString("webview_site_sound", "passed");
    }

    private void awaitFullscreenElement(PageSession session, boolean fullscreen) throws Exception {
        long end = SystemClock.elapsedRealtime() + 10_000;
        do {
            if (Boolean.toString(fullscreen).equals(
                    evaluate(session, "Boolean(document.fullscreenElement)"))) {
                return;
            }
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < end);
        throw new AssertionError("The page fullscreen state did not change to " + fullscreen);
    }

    private PageExternalNavigation awaitExternalNavigation(List<PageExternalNavigation> requests, String url)
            throws Exception {
        await(() -> requests.stream().anyMatch(request -> url.equals(request.url())),
                "WebView did not dispatch " + url);
        return requests.stream().filter(request -> url.equals(request.url())).findFirst().orElseThrow();
    }

    private void checkZoomLayout(PageSession session, double expectedWidth) throws Exception {
        int width = getRenderedZoomWidth(session);
        require(
                Math.abs(width - expectedWidth) < 3,
                "Rendered box width " + width + " differs from " + expectedWidth);
    }

    private int getRenderedZoomWidth(PageSession session) throws Exception {
        waitForVisualState((WebView) main(session::getSurface));
        return main(
                () -> {
                    var bitmap = session.captureThumbnail(0.5f);
                    require(bitmap != null, "The test WebView was not drawable");
                    try {
                        int width = 0;
                        while (width < bitmap.getWidth()) {
                            int pixel = bitmap.getPixel(width, 3);
                            if (Color.red(pixel) < 200 || Color.green(pixel) > 20) break;
                            width++;
                        }
                        return width;
                    } finally {
                        bitmap.recycle();
                    }
                });
    }

    void runSafeBrowsingPreferenceCheck(Bundle results) throws Exception {
        main(
                () -> {
                    if (!WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
                        results.putString("page_safe_browsing", "unsupported");
                        return;
                    }
                    var context = mInstrumentation.getTargetContext();
                    var startup = new WebViewBrowserStartup(context, Runnable::run);
                    startup.startSynchronously(false);
                    var factory = startup.getProfilePageSessions().getFactory(null, null);
                    require(factory != null, "Regular profile session factory unavailable");
                    var page = factory.create(context, view -> {}, new PageLoadObserver() {});
                    try {
                        page.prepareNewPage(false, false).attach();
                        var first = (WebView) page.getSurface();
                        require(
                                first != null
                                        && WebSettingsCompat.getSafeBrowsingEnabled(first.getSettings()),
                                "Safe Browsing is disabled by default");
                        var next = page.prepareNewPage(false, false);
                        page.setSafeBrowsingEnabled(false);
                        require(!WebSettingsCompat.getSafeBrowsingEnabled(first.getSettings()),
                                "Active page did not receive the disabled setting");
                        next.attach();
                        var replacement = (WebView) page.getSurface();
                        require(
                                replacement != null
                                        && replacement != first
                                        && !WebSettingsCompat.getSafeBrowsingEnabled(
                                                replacement.getSettings()),
                                "Prepared page did not receive the disabled setting");
                        page.setSafeBrowsingEnabled(true);
                        require(WebSettingsCompat.getSafeBrowsingEnabled(replacement.getSettings()),
                                "Active page did not restore the enabled setting");
                        results.putString("page_safe_browsing", "active_and_prepared_views_updated");
                    } finally {
                        page.close();
                    }
                });
    }

    void runThirdPartyCookiePreferenceCheck(Bundle results) throws Exception {
        boolean supportsPrivate = supportsManagedPrivateProfiles();
        main(
                () -> {
                    var context = mInstrumentation.getTargetContext();
                    var startup = new WebViewBrowserStartup(context, Runnable::run);
                    startup.startSynchronously(false);
                    var factories = startup.getProfilePageSessions();
                    var manager = CookieManager.getInstance();
                    var page = factories.getFactory(null, null)
                            .create(context, view -> {}, new PageLoadObserver() {});
                    try {
                        page.prepareNewPage(false, false).attach();
                        var first = (WebView) page.getSurface();
                        require(first != null && !manager.acceptThirdPartyCookies(first),
                                "The unconfigured session allows third-party cookies");
                        var next = page.prepareNewPage(false, false);
                        page.setThirdPartyCookiePolicy(url -> true);
                        require(manager.acceptThirdPartyCookies(first),
                                "The active WebView did not allow third-party cookies");
                        next.attach();
                        var replacement = (WebView) page.getSurface();
                        require(replacement != null && replacement != first
                                        && manager.acceptThirdPartyCookies(replacement),
                                "The prepared WebView did not allow third-party cookies");
                        page.setThirdPartyCookiePolicy(url -> false);
                        require(!manager.acceptThirdPartyCookies(replacement),
                                "The active WebView did not block third-party cookies");
                    } finally {
                        page.close();
                    }
                    results.putString("regular_third_party_cookies", "active_and_prepared_updated");

                    if (supportsPrivate) {
                        var privatePage = factories.getFactory(null, MANAGED_PRIVATE)
                                .create(context, view -> {}, new PageLoadObserver() {});
                        try {
                            privatePage.prepareNewPage(false, false).attach();
                            var view = (WebView) privatePage.getSurface();
                            require(view != null && !manager.acceptThirdPartyCookies(view),
                                    "A private WebView allowed third-party cookies by default");
                            privatePage.setThirdPartyCookiePolicy(url -> true);
                            require(manager.acceptThirdPartyCookies(view),
                                    "A private WebView ignored an explicit exception");
                            privatePage.setThirdPartyCookiePolicy(url -> false);
                            require(!manager.acceptThirdPartyCookies(view),
                                    "A private WebView retained a removed exception");
                            results.putString("private_third_party_cookies", "blocked_and_exception_removed");
                        } finally {
                            privatePage.close();
                        }
                    }
                });
    }

    void runNetworkWarmupCheck(Bundle results) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var startup = new WebViewBrowserStartup(context, Runnable::run);
        String profile = "warmup-check";
        try (var server = new FixtureServer(createTlsFixture().socket(), "https", 0)) {
            String url = server.url("profilecache");
            main(
                    () -> {
                        require(!startup.preconnect(profile, url), "Preconnect before startup");
                        require(!startup.prefetch(profile, url), "Prefetch before startup");
                        startup.startSynchronously(false);
                        startup.setProfileNetworkRestrictions(true, false);
                        require(!startup.preconnect(profile, url), "Restricted preconnect started");
                        require(!startup.prefetch(profile, url), "Restricted prefetch started");
                        startup.setProfileNetworkRestrictions(false, false);
                        require(
                                !startup.preconnect(profile, "data:text/plain,warmup"),
                                "Non-network preconnect started");
                        require(
                                !startup.prefetch(profile, url.replace("https:", "http:")),
                                "Insecure prefetch started");
                    });
            boolean supported =
                    main(
                            () ->
                                    WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
                                            && WebViewFeature.isFeatureSupported(
                                                    WebViewFeature.PROFILE_URL_PREFETCH));
            require(main(() -> startup.prefetch(profile, url)) == supported,
                    "Prefetch result did not match the WebView provider capability");
            if (supported) {
                await(
                        () -> server.profileCacheRequests.get() == 1,
                        "WebView did not prefetch the HTTPS main resource");
            }
            results.putString("network_prefetch", supported ? "https_request_received" : "unsupported");
        }
        try (var socket = createTlsFixture().socket()) {
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            socket.setSoTimeout(15_000);
            String url = "https://127.0.0.1:" + socket.getLocalPort() + "/warmup";
            boolean supported =
                    main(
                            () ->
                                    WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
                                            && WebViewFeature.isFeatureSupported(WebViewFeature.PRECONNECT));
            require(main(() -> startup.preconnect(profile, url)) == supported,
                    "Preconnect result did not match the WebView provider capability");
            if (supported) {
                try (var connection = socket.accept()) {
                    require(connection.isConnected(), "No WebView preconnect socket");
                }
            }
            results.putString("network_preconnect", supported ? "connection_received" : "unsupported");
        }
        results.putString("network_warmup_guards", "passed");
    }

    void runNetworkRestrictionCheck(Bundle results) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var startup = new WebViewBrowserStartup(context, Runnable::run);
        main(() -> startup.startSynchronously(false));
        var factories = startup.getProfilePageSessions();
        boolean privateSupported = supportsManagedPrivateProfiles();
        var regularFactory = main(() -> factories.getFactory(null, null));
        var blockedFactory =
                privateSupported
                        ? main(() -> factories.getFactory(null, MANAGED_PRIVATE))
                        : regularFactory;
        var events = new LoadEvents();
        try (var server = new FixtureServer(0)) {
            var regular = createManagedSession(regularFactory, server);
            var existing =
                    privateSupported
                            ? createManagedSession(blockedFactory, server, events)
                            : regular;
            var fresh =
                    main(
                            () -> {
                                startup.setProfileNetworkRestrictions(
                                        !privateSupported, privateSupported);
                                var session = blockedFactory.create(context, view -> {}, events);
                                session.prepareNewPage(false, false).attach();
                                return session;
                            });
            String url = server.url("rejected");
            try {
                main(
                        () -> {
                            require(
                                    ((WebView) existing.getSurface())
                                            .getSettings()
                                            .getBlockNetworkLoads(),
                                    "The active profile did not receive the new restriction");
                            require(
                                    ((WebView) fresh.getSurface())
                                            .getSettings()
                                            .getBlockNetworkLoads(),
                                    "The new view did not inherit the restriction");
                            if (privateSupported) {
                                require(
                                        !((WebView) regular.getSurface())
                                                .getSettings()
                                                .getBlockNetworkLoads(),
                                        "The restriction affected the regular profile");
                            }
                            fresh.navigate(request(url, null));
                        });
                await(
                        () -> events.sequence.contains("fail " + url),
                        "Restricted navigation did not fail");
                require(
                        !server.receivedRejectedRequest.get(),
                        "Restricted request reached the server");
                main(
                        () -> {
                            startup.setProfileNetworkRestrictions(false, false);
                            fresh.navigate(request(url, null));
                        });
                await(
                        server.receivedRejectedRequest::get,
                        "Removing the restriction did not reopen the network");
            } finally {
                main(
                        () -> {
                            startup.setProfileNetworkRestrictions(false, false);
                            fresh.close();
                            if (existing != regular) existing.close();
                            regular.close();
                        });
            }
        }
        results.putString("webview_profile_network_restrictions", "passed");
        results.putBoolean("private_profile_isolation_checked", privateSupported);
    }

    void runSiteSettingsDeletion(Bundle results) throws Exception {
        if (!supportsManagedPrivateProfiles()) {
            results.putString("webview_site_settings_deletion", "unsupported");
            return;
        }
        var context = mInstrumentation.getTargetContext();
        var startup = new WebViewBrowserStartup(context, Runnable::run);
        main(() -> startup.startSynchronously(false));
        var factories = startup.getProfilePageSessions();
        var events = new PermissionEvents();
        var privateEvents = new PermissionEvents();
        var namedFactory = main(() -> factories.getFactory(MANAGED_REGULAR, null));
        var secondFactory = main(() -> factories.getFactory(MANAGED_REGULAR, null));
        var privateFactory = main(() -> factories.getFactory(MANAGED_REGULAR, MANAGED_PRIVATE));
        try (var server = new FixtureServer(0)) {
            String origin = "http://127.0.0.1:" + server.port();
            var named = createManagedSession(namedFactory, server, events);
            var secondTab =
                    createManagedSession(secondFactory, server, new PermissionEvents());
            var privateTab = createManagedSession(privateFactory, server, privateEvents);
            try {
                main(
                        () -> {
                            long now = System.currentTimeMillis();
                            String settingsName =
                                    "vium_web_permissions_named_"
                                            + Base64.encodeToString(
                                                    managedProfileOf(named)
                                                            .getName()
                                                            .getBytes(StandardCharsets.UTF_8),
                                                    Base64.URL_SAFE
                                                            | Base64.NO_PADDING
                                                            | Base64.NO_WRAP);
                            String keyPrefix = origin + " " + origin + " ";
                            String alias = "http://127.0.0.1:81";
                            String separate = "https://site-settings-counter.test";
                            context.getSharedPreferences(settingsName, 0)
                                    .edit()
                                    .putString(
                                            keyPrefix + "LOCATION",
                                            "BLOCK:" + (now - TimeUnit.HOURS.toMillis(2)))
                                    .putString(keyPrefix + "MICROPHONE", "BLOCK")
                                    .putString(alias + " " + alias + " CAMERA", "BLOCK:" + now)
                                    .putString(
                                            separate + " " + separate + " LOCATION", "ALLOW:" + now)
                                    .apply();

                            var incognitoRequest = requestCamera(privateTab, origin);
                            require(privateEvents.started.size() == 1, "Private prompt missing");
                            privateEvents.started.get(0).respond(Decision.BLOCK);
                            require(incognitoRequest.denied, "Private rule was not installed");

                            var first = requestCamera(named, origin);
                            require(events.started.size() == 1, "Regular prompt missing");
                            events.started.get(0).respond(Decision.ALLOW_ONCE);
                            require(first.granted != null, "One-time grant failed");
                            require(
                                    named.getPagePermissionSettings().decisions().get(Kind.CAMERA)
                                                    == Decision.ALLOW_ONCE
                                            && secondTab
                                                            .getPagePermissionSettings()
                                                            .decisions()
                                                            .get(Kind.CAMERA)
                                                    == null
                                            && !secondTab.revokePageOneTimePermission(
                                                    origin, Kind.CAMERA),
                                    "Page Info one-time state was not scoped to the active tab");
                            require(
                                    requestCamera(named, origin).granted != null
                                            && events.started.size() == 1,
                                    "One-time grant was not reused within the tab");
                            require(
                                    requestCamera(secondTab, origin).granted == null,
                                    "One-time grant leaked into another tab");

                            long lowerBound = now - TimeUnit.MINUTES.toMillis(15);
                            require(
                                    WebViewProfileSessions.countSiteSettings(
                                                    context,
                                                    MANAGED_REGULAR,
                                                    null,
                                                    lowerBound,
                                                    Long.MAX_VALUE)
                                            == 2,
                                    "Settings count did not deduplicate permissions and ports");
                            WebViewProfileSessions.clearSiteSettings(
                                    context, MANAGED_REGULAR, null, lowerBound, Long.MAX_VALUE);
                            var afterClearing = requestCamera(named, origin);
                            require(
                                    afterClearing.granted == null && events.started.size() == 2,
                                    "The cleared one-time grant still authorized access");
                            events.started.get(1).respond(Decision.ALLOW);
                            require(
                                    secondTab
                                                    .getPagePermissionSettings()
                                                    .decisions()
                                                    .get(Kind.CAMERA)
                                            == Decision.ALLOW,
                                    "Stored permission was not reflected in another tab");

                            WebViewProfileSessions.clearSiteSettings(
                                    context, MANAGED_REGULAR, null, lowerBound, Long.MAX_VALUE);
                            require(
                                    WebViewProfileSessions.countSiteSettings(
                                                            context,
                                                            MANAGED_REGULAR,
                                                            null,
                                                            lowerBound,
                                                            Long.MAX_VALUE)
                                                    == 0
                                            && WebViewProfileSessions.countSiteSettings(
                                                            context,
                                                            MANAGED_REGULAR,
                                                            null,
                                                            Long.MIN_VALUE,
                                                            Long.MAX_VALUE)
                                                    == 1,
                                    "Range and all-time counts disagree with the remaining rules");
                            var remaining = secondTab.getPagePermissionSettings().decisions();
                            require(
                                    remaining.size() == 2
                                            && remaining.get(Kind.LOCATION) == Decision.BLOCK
                                            && remaining.get(Kind.MICROPHONE) == Decision.BLOCK,
                                    "Time-filtered deletion changed old or undated rules");
                            WebViewProfileSessions.clearSiteSettings(
                                    context, MANAGED_REGULAR, null, Long.MIN_VALUE, Long.MAX_VALUE);
                            require(
                                    secondTab.getPagePermissionSettings().decisions().isEmpty(),
                                    "All-time deletion retained old site settings");
                            require(
                                    privateTab
                                                    .getPagePermissionSettings()
                                                    .decisions()
                                                    .get(Kind.CAMERA)
                                            == Decision.BLOCK,
                                    "Regular settings deletion affected private browsing");
                            require(
                                    WebViewProfileSessions.countSiteSettings(
                                                    context,
                                                    MANAGED_REGULAR,
                                                    MANAGED_PRIVATE,
                                                    Long.MIN_VALUE,
                                                    Long.MAX_VALUE)
                                            == 1,
                                    "Private settings count lost the private rule");
                            WebViewProfileSessions.clearSiteSettings(
                                    context,
                                    MANAGED_REGULAR,
                                    MANAGED_PRIVATE,
                                    Long.MIN_VALUE,
                                    Long.MAX_VALUE);
                            require(
                                    privateTab.getPagePermissionSettings().decisions().isEmpty(),
                                    "Private site settings were not cleared");

                            var store = startup.getSitePermissionStore(MANAGED_REGULAR, null);
                            var privateStore =
                                    startup.getSitePermissionStore(
                                            MANAGED_REGULAR, MANAGED_PRIVATE);
                            var pending = requestCamera(named, origin);
                            var pendingPrompt = events.started.get(events.started.size() - 1);
                            store.setEnabled(Kind.CAMERA, false);
                            try {
                                pendingPrompt.respond(Decision.ALLOW);
                                require(pending.denied, "A stale prompt bypassed the new default");
                                require(
                                        requestCamera(secondTab, origin).denied
                                                && !privateStore.isEnabled(Kind.CAMERA)
                                                && requestCamera(privateTab, origin).denied,
                                        "Camera default did not apply across tabs");
                                store.setDecision(origin, origin, Kind.CAMERA, Decision.ALLOW);
                                require(
                                        requestCamera(secondTab, origin).granted != null
                                                && store.getRules(Kind.CAMERA).size() == 1
                                                && privateStore.getRules(Kind.CAMERA).isEmpty(),
                                        "Rule did not apply in the selected profile only");
                                store.setDecision(origin, origin, Kind.CAMERA, null);
                                require(
                                        requestCamera(secondTab, origin).denied,
                                        "Reset rule did not restore the default");
                                var prefs = context.getSharedPreferences(settingsName, 0);
                                String obsoleteRule = keyPrefix + "OBSOLETE";
                                prefs.edit().putString(obsoleteRule, "unreadable").apply();
                                WebViewProfileSessions.clearSiteSettings(
                                        context,
                                        MANAGED_REGULAR,
                                        null,
                                        Long.MIN_VALUE,
                                        Long.MAX_VALUE);
                                require(
                                        !store.isEnabled(Kind.CAMERA)
                                                && !prefs.contains(obsoleteRule),
                                        "Clearing site exceptions did not preserve only the"
                                            + " default");
                            } finally {
                                store.setEnabled(Kind.CAMERA, true);
                            }
                            var temporary = requestCamera(named, origin);
                            events.started
                                    .get(events.started.size() - 1)
                                    .respond(Decision.ALLOW_ONCE);
                            require(
                                    temporary.granted != null
                                            && !named.revokePageOneTimePermission(
                                                    "https://other.example", Kind.CAMERA)
                                            && named.revokePageOneTimePermission(
                                                    origin, Kind.CAMERA)
                                            && !named.revokePageOneTimePermission(
                                                    origin, Kind.CAMERA)
                                            && named.getPagePermissionSettings()
                                                    .decisions()
                                                    .isEmpty()
                                            && requestCamera(named, origin).granted == null,
                                    "Revoking a one-time grant did not restore the page prompt");
                        });
                results.putString("webview_site_settings_deletion", "passed");
            } finally {
                main(
                        () -> {
                            privateTab.close();
                            secondTab.close();
                            named.close();
                        });
            }
        }
    }

    private static MediaRequest requestCamera(WebViewPageSession session, String origin) {
        var request = new MediaRequest(origin, PermissionRequest.RESOURCE_VIDEO_CAPTURE);
        ((WebView) session.getSurface()).getWebChromeClient().onPermissionRequest(request);
        return request;
    }

    void runProfileDataDeletion(Bundle results) throws Exception {
        if (!supportsManagedPrivateProfiles()) {
            boolean accepted =
                    main(
                            () ->
                                    WebViewProfileSessions.clearProfileData(
                                            mInstrumentation.getTargetContext(),
                                            MANAGED_REGULAR,
                                            MANAGED_PRIVATE, true, true,
                                            () -> {
                                                throw new AssertionError("Unexpected deletion");
                                            }));
            require(!accepted, "Provider accepted an unsupported isolated deletion");
            results.putString("webview_profile_data_deletion", "unsupported");
            return;
        }

        var context = mInstrumentation.getTargetContext();
        var startup = new WebViewBrowserStartup(context, Runnable::run);
        main(() -> startup.startSynchronously(false));
        var factories = startup.getProfilePageSessions();
        var defaultFactory = main(() -> factories.getFactory(null, null));
        var namedFactory = main(() -> factories.getFactory(MANAGED_REGULAR, null));
        var privateFactory = main(() -> factories.getFactory(MANAGED_REGULAR, MANAGED_PRIVATE));
        var profileNames = main(() -> Set.copyOf(ProfileStore.getInstance().getAllProfileNames()));
        clearManagedProfile("unused-regular-for-data-deletion", null);
        require(
                main(() -> Set.copyOf(ProfileStore.getInstance().getAllProfileNames()))
                        .equals(profileNames),
                "Clearing unused profile data created a provider profile");
        try (var server = new FixtureServer(0)) {
            var defaultSession = createManagedSession(defaultFactory, server);
            var named = createManagedSession(namedFactory, server);
            var privateSession = createManagedSession(privateFactory, server);
            try {
                rememberManagedProfile(defaultSession, "default");
                rememberManagedProfile(named, "named");
                rememberManagedProfile(privateSession, "private");

                String namedCache = readManagedCache(named);
                String defaultCache = readManagedCache(defaultSession);
                require(!defaultCache.equals(namedCache), "Named profile shared another cache");
                require(readManagedCache(named).equals(namedCache), "Response was not cached");

                clearManagedProfile(MANAGED_REGULAR, null, false, true);
                require(managedProfileValue(named).equals("\"named|named\""), "Cache deletion logged out the user");
                String refreshed = readManagedCache(named);
                require(!refreshed.equals(namedCache), "Cache-only deletion retained responses");
                clearManagedProfile(MANAGED_REGULAR, null, true, false);
                require(managedProfileValue(named).equals("\"|\""), "Site-only deletion retained storage");
                require(readManagedCache(named).equals(refreshed), "Site-only deletion purged cached files");
                rememberManagedProfile(named, "named");
                namedCache = refreshed;
                clearManagedProfile(MANAGED_REGULAR, null);
                require(managedProfileValue(named).equals("\"|\""), "Named storage survived");
                require(!readManagedCache(named).equals(namedCache), "Named cache survived");
                require(
                        managedProfileValue(defaultSession).equals("\"default|default\"")
                                && readManagedCache(defaultSession).equals(defaultCache),
                        "Named deletion affected the default profile");
                require(
                        managedProfileValue(privateSession).equals("\"private|private\""),
                        "Named deletion affected a private profile");

                clearManagedProfile(MANAGED_REGULAR, MANAGED_PRIVATE);
                require(
                        managedProfileValue(privateSession).equals("\"|\""),
                        "Private storage survived");
                require(
                        managedProfileValue(defaultSession).equals("\"default|default\""),
                        "Private deletion affected a regular profile");
                clearManagedProfile(null, null);
                require(
                        managedProfileValue(defaultSession).equals("\"|\""),
                        "Default storage survived");
                results.putString("webview_profile_data_deletion", "passed");
            } finally {
                main(
                        () -> {
                            privateSession.close();
                            named.close();
                            defaultSession.close();
                        });
            }
        }
    }

    private void clearManagedProfile(String regularId, String offTheRecordId) throws Exception {
        clearManagedProfile(regularId, offTheRecordId, true, true);
    }

    private void clearManagedProfile(String regularId, String offTheRecordId,
            boolean siteData, boolean cache) throws Exception {
        var deleted = new CompletableFuture<Boolean>();
        boolean accepted =
                main(
                        () ->
                                WebViewProfileSessions.clearProfileData(
                                        mInstrumentation.getTargetContext(),
                                        regularId,
                                        offTheRecordId, siteData, cache,
                                        () ->
                                                deleted.complete(
                                                        Looper.myLooper()
                                                                == Looper.getMainLooper())));
        require(accepted, "Provider rejected profile deletion");
        require(deleted.get(15, TimeUnit.SECONDS), "Deletion callback ran off the main thread");
    }

    private String readManagedCache(PageSession session) throws Exception {
        evaluate(
                session,
                """
                document.title = 'waiting';
                fetch('/profilecache').then(response => response.text())
                  .then(value => document.title = 'cache:' + value);
                """);
        var view = (WebView) main(session::getSurface);
        await(() -> view.getTitle().startsWith("cache:"), "Could not fetch cache fixture");
        return main(view::getTitle);
    }

    private void checkManagedProfileLifecycle(FixtureServer server) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var pendingWrites = new ArrayDeque<Runnable>();
        var startup = new WebViewBrowserStartup(context, pendingWrites::add);
        main(startup::flushPersistentProfileData);
        require(pendingWrites.isEmpty(), "Background persistence started the provider");
        main(() -> startup.startSynchronously(false));
        var factories = startup.getProfilePageSessions();
        var regularFactory = main(() -> factories.getFactory(MANAGED_REGULAR, null));
        var privateFactory = main(() -> factories.getFactory(MANAGED_REGULAR, MANAGED_PRIVATE));
        var anotherRegularFactory =
                main(() -> factories.getFactory(MANAGED_REGULAR + "-other", MANAGED_PRIVATE));
        var regular = createManagedSession(regularFactory, server);
        var privateTab = createManagedSession(privateFactory, server);
        var otherWindow = createManagedSession(privateFactory, server);
        var unrelated = createManagedSession(anotherRegularFactory, server);
        try {
            rememberManagedProfile(regular, "regular");
            rememberManagedProfile(privateTab, "private");
            require(
                    managedProfileValue(otherWindow).equals("\"private|private\""),
                    "Private tabs in different windows did not share their browsing state");
            require(
                    managedProfileValue(unrelated).equals("\"|\""),
                    "Two regular profiles shared their private browsing state");
            require(
                    managedProfileValue(regular).equals("\"regular|regular\""),
                    "A private page modified its regular profile");

            String regularCache = readManagedCache(regular);
            String privateCache = readManagedCache(privateTab);
            String retiredName = main(() -> managedProfileOf(privateTab).getName());
            main(privateTab::close);
            require(
                    managedProfileValue(otherWindow).equals("\"private|private\""),
                    "Closing one window cleared another window's private state");
            require(readManagedCache(otherWindow).equals(privateCache),
                    "Closing one private window evicted the shared cache");
            main(otherWindow::close);
            await(
                    () -> {
                        var store = ProfileStore.getInstance();
                        if (!store.getAllProfileNames().contains(retiredName)) return true;
                        Profile retired = store.getProfile(retiredName);
                        if (retired == null) return true;
                        String cookies =
                                retired.getCookieManager().getCookie(server.url("profile"));
                        return cookies == null || !cookies.contains(MANAGED_COOKIE);
                    },
                    "Closing the last private session did not clear its cookies");

            if (main(() -> ProfileStore.getInstance().getAllProfileNames().contains(retiredName))) {
                var retired = createSession(retiredName);
                try {
                    navigate(retired, server, "profile", () -> {
                        retired.prepareNewPage(false, false).attach();
                        retired.navigate(request(server.url("profile"), null));
                    });
                    require(managedProfileValue(retired).equals("\"|\""),
                            "Retired profile still has site data");
                    require(!readManagedCache(retired).equals(privateCache),
                            "Retired profile still has HTTP cache entries");
                } finally {
                    main(retired::close);
                }
            }
            require(readManagedCache(regular).equals(regularCache)
                            && managedProfileValue(regular).equals("\"regular|regular\""),
                    "Retiring a private profile cleared regular browsing data");
            WebViewPageSession newPrivate = createManagedSession(privateFactory, server);
            require(
                    !main(() -> managedProfileOf(newPrivate).getName()).equals(retiredName),
                    "A new private session reused a retired profile");
            require(
                    managedProfileValue(newPrivate).equals("\"|\""),
                    "Cookies or JavaScript storage leaked into a new private session");
            rememberManagedProfile(newPrivate, "crash");
            String orphan = main(() -> managedProfileOf(newPrivate).getName());
            main(startup::flushPersistentProfileData);
            require(
                    pendingWrites.size() == 1,
                    "Cookie persistence did not queue a background write");
            pendingWrites.removeFirst().run();
            main(() -> managedProfileOf(newPrivate).getCookieManager().flush());
            require(
                    context.getSharedPreferences("vium-profile-fixture", 0)
                            .edit()
                            .putString("orphan", orphan)
                            .commit(),
                    "Could not record the profile for the force-stop test");
        } finally {
            main(
                    () -> {
                        unrelated.close();
                        privateTab.close();
                        otherWindow.close();
                        regular.close();
                    });
        }
    }

    private void checkManagedProfileAfterRestart(FixtureServer server) throws Exception {
        var context = mInstrumentation.getTargetContext();
        String orphan =
                context.getSharedPreferences("vium-profile-fixture", 0).getString("orphan", "");
        require(!orphan.isEmpty(), "The previous process did not record a private profile");
        var startup = new WebViewBrowserStartup(context, Runnable::run);
        main(
                () -> {
                    var store = ProfileStore.getInstance();
                    require(
                            store.getAllProfileNames().contains(orphan),
                            "The force-stop fixture did not leave a profile to clean");
                    startup.startSynchronously(false);
                    require(
                            !store.getAllProfileNames().contains(orphan),
                            "Browser startup left the previous process's private profile");
                });
        var factories = startup.getProfilePageSessions();
        var regular =
                createManagedSession(
                        main(() -> factories.getFactory(MANAGED_REGULAR, null)), server);
        var privateTab =
                createManagedSession(
                        main(() -> factories.getFactory(MANAGED_REGULAR, MANAGED_PRIVATE)), server);
        try {
            require(
                    managedProfileValue(regular).equals("\"regular|regular\""),
                    "Private startup cleanup removed the regular profile's cookies or storage");
            require(
                    managedProfileValue(privateTab).equals("\"|\""),
                    "A private profile reopened with the previous process's site data");
        } finally {
            main(privateTab::close);
            main(regular::close);
        }
    }

    private WebViewPageSession createManagedSession(
            PageSessionFactory factory, FixtureServer server) throws Exception {
        return createManagedSession(factory, server, new PageLoadObserver() {}, false);
    }

    private WebViewPageSession createManagedSession(
            PageSessionFactory factory, FixtureServer server, PageLoadObserver observer)
            throws Exception {
        return createManagedSession(factory, server, observer, true);
    }

    private WebViewPageSession createManagedSession(
            PageSessionFactory factory,
            FixtureServer server,
            PageLoadObserver observer,
            boolean attachToHost)
            throws Exception {
        var session =
                main(
                        () -> {
                            var context = mInstrumentation.getTargetContext();
                            if (!attachToHost) {
                                return (WebViewPageSession)
                                        factory.create(context, view -> {}, observer);
                            }
                            var host = new FrameLayout(context);
                            return (WebViewPageSession)
                                    factory.create(
                                            context,
                                            view -> {
                                                host.removeAllViews();
                                                if (view != null) host.addView(view);
                                            },
                                            observer);
                        });
        navigate(
                session,
                server,
                "profile",
                () -> {
                    session.prepareNewPage(false, false).attach();
                    session.navigate(request(server.url("profile"), null));
                });
        return session;
    }

    private static Profile managedProfileOf(PageSession session) {
        return WebViewCompat.getProfile((WebView) session.getSurface());
    }

    private void rememberManagedProfile(PageSession session, String value) throws Exception {
        require(
                evaluate(
                                session,
                                "document.cookie='"
                                        + MANAGED_COOKIE
                                        + "="
                                        + value
                                        + ";Max-Age=7200;Path=/';"
                                        + "localStorage.setItem('"
                                        + MANAGED_COOKIE
                                        + "','"
                                        + value
                                        + "');true")
                        .equals("true"),
                "Could not write test cookies and site storage");
    }

    private String managedProfileValue(PageSession session) throws Exception {
        return evaluate(
                session,
                """
(() => {
  const entry = document.cookie.split('; ').find(cookie => cookie.startsWith('vium_managed_profile='));
  return (entry ? entry.substring(entry.indexOf('=') + 1) : '') +
    '|' + (localStorage.getItem('vium_managed_profile') || '');
})()
""");
    }

    private String evaluate(PageSession session, String script) throws Exception {
        var result = new CompletableFuture<String>();
        main(() -> ((WebView) session.getSurface()).evaluateJavascript(script, result::complete));
        return result.get(10, TimeUnit.SECONDS);
    }

    private static final class PageWindowHost implements PageLoadObserver {
        final FileChooserTestActivity activity;
        final List<Boolean> handoffs = new ArrayList<>();
        WebViewPageSession opener;
        PageSession child;
        PageWindowRequest lastRequest;
        boolean accept;
        int requestCount;
        int closeCount;

        PageWindowHost(FileChooserTestActivity activity) {
            this.activity = activity;
        }

        @Override
        public boolean onPageWindowRequested(PageWindowRequest request) {
            requestCount++;
            lastRequest = request;
            request.handoffResult().thenAccept(handoffs::add);
            child =
                    request.sessionFactory()
                            .create(
                                    activity,
                                    surface ->
                                            activity.attach(
                                                    surface == null
                                                            ? opener.getSurface()
                                                            : surface),
                                    new PageLoadObserver() {
                                        @Override
                                        public void onPageWindowCloseRequested() {
                                            closeCount++;
                                            child.close();
                                        }
                                    });
            require(!child.hasPage() && child.getSurface() == null, "Child session was not blank");
            child.prepareNewPage(false, false).attach();
            return accept;
        }
    }

    private void checkDownloadRequest(FixtureServer server, Bundle results) throws Exception {
        var downloads = new ArrayList<PageDownloadRequest>();
        var session =
                createSession(
                        null,
                        new PageLoadObserver() {
                            @Override
                            public void onPageDownloadRequested(PageDownloadRequest request) {
                                downloads.add(request);
                            }
                        });
        try {
            main(() -> session.prepareNewPage(false, false).attach());
            navigate(
                    session,
                    server,
                    "plain",
                    () -> session.navigate(request(server.url("plain"), null)));
            main(() -> session.navigate(request(server.url("attachment"), null)));
            await(() -> downloads.size() == 1, "Attachment did not reach the download observer");
            main(
                    () -> {
                        PageDownloadRequest download = downloads.get(0);
                        require(
                                download.url().equals(server.url("attachment"))
                                        && "text/plain".equals(download.mimeType())
                                        && "attachment; filename=fixture.txt"
                                                .equals(download.contentDisposition())
                                        && download.contentLength()
                                                == FixtureServer.DOWNLOAD_BODY.length()
                                        && download.confirmedGet()
                                        && download.userAgent() != null
                                        && !download.userAgent().isEmpty(),
                                "Attachment metadata differs: " + download);
                        require(
                                !session.hasPendingNonNtpNavigation(),
                                "Download left a pending navigation");
                        require(
                                pageTitle(session).equals("plain"),
                                "Attachment replaced the current page");
                    });
            require(
                    server.receivedAttachmentGet.get(),
                    "WebView did not request the attachment with GET");

            main(() -> session.navigate(request(server.url("redirectattachment"), null)));
            await(() -> downloads.size() == 2, "Redirected attachment did not reach the observer");
            main(
                    () -> {
                        require(
                                downloads.get(1).url().equals(server.url("attachment"))
                                        && downloads.get(1).confirmedGet(),
                                "Redirected attachment did not confirm the final GET request");
                        require(
                                !session.hasPendingNonNtpNavigation(),
                                "Redirected attachment kept a pending navigation");
                        require(pageTitle(session).equals("plain"), "Redirect replaced the page");
                    });

            main(
                    () ->
                            session.navigate(
                                    request(
                                            server.url("postattachment"),
                                            "field=value".getBytes(StandardCharsets.US_ASCII))));
            await(
                    () -> server.receivedAttachmentPost.get(),
                    "WebView did not submit the original POST body");
            await(() -> downloads.size() == 3, "POST attachment did not reach the observer");
            main(
                    () ->
                            require(
                                    downloads.get(2).url().equals(server.url("postattachment"))
                                            && !downloads.get(2).confirmedGet(),
                                    "POST attachment was incorrectly marked for GET replay"));
            results.putString(
                    "webview_download_attachment",
                    "direct and redirected GET metadata and previous-page state passed");
            results.putString(
                    "webview_download_post", "download listener also fires for POST attachments");
        } finally {
            main(session::close);
        }
    }

    private static final class FileChooserEvents implements PageLoadObserver {
        final List<PageFileChooserRequest> requests = new ArrayList<>();
        final List<PageFileChooserRequest> canceled = new ArrayList<>();

        @Override
        public void onPageFileChooserRequested(PageFileChooserRequest request) {
            requests.add(request);
        }

        @Override
        public void onPageFileChooserCanceled(PageFileChooserRequest request) {
            canceled.add(request);
        }
    }

    private void checkFileChooser(FixtureServer server) throws Exception {
        var context = mInstrumentation.getTargetContext();
        var directory = new File(context.getCacheDir(), "file-chooser-fixtures").toPath();
        Files.createDirectories(directory);
        var first =
                Files.write(
                        directory.resolve("first.txt"),
                        "first contents".getBytes(StandardCharsets.UTF_8));
        var second =
                Files.write(
                        directory.resolve("second.txt"),
                        "second contents".getBytes(StandardCharsets.UTF_8));
        String authority = context.getPackageName() + ".files";
        Uri firstUri = FileProvider.getUriForFile(context, authority, first.toFile());
        Uri secondUri = FileProvider.getUriForFile(context, authority, second.toFile());
        var activity =
                (FileChooserTestActivity)
                        mInstrumentation.startActivitySync(
                                new Intent(context, FileChooserTestActivity.class)
                                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var events = new FileChooserEvents();
        var session = main(() -> new WebViewPageSession(activity, null, activity::attach, events));
        try {
            await(() -> activity.hasWindowFocus(), "File chooser fixture has no foreground window");
            String path = "upload";
            navigate(
                    session,
                    server,
                    path,
                    () -> {
                        session.prepareNewPage(false, false).attach();
                        session.navigate(request(server.url(path), null));
                    });

            tapFixtureRow(session, 0);
            var single = awaitFileChooser(events, 0);
            require(
                    single.mode() == Mode.OPEN
                            && single.acceptedTypes().contains("text/plain")
                            && !single.capture()
                            && !single.readWrite(),
                    "Single-file request did not preserve its picker parameters: " + single);
            main(
                    () -> {
                        session.setVisibility(PageVisibility.OCCLUDED);
                        require(
                                events.canceled.isEmpty(),
                                "External picker occlusion canceled the upload");
                        single.respond(Collections.singletonList(firstUri));
                        session.setVisibility(PageVisibility.VISIBLE);
                    });
            await(
                    () -> pageTitle(session).equals("one:first.txt=first contents"),
                    "The page could not read the selected file");
            String upload = server.receivedFileUpload.get();
            require(
                    hasUpload(upload, "first.txt", "first contents")
                            && !upload.contains("second.txt"),
                    "Single-file upload had the wrong name, body or file count");

            tapFixtureRow(session, 1);
            var multiple = awaitFileChooser(events, 1);
            require(multiple.mode() == Mode.OPEN_MULTIPLE, "Multiple-file mode was lost");
            main(() -> multiple.respond(Arrays.asList(firstUri, secondUri)));
            await(
                    () ->
                            pageTitle(session)
                                    .equals(
                                            "two:first.txt=first contents|second.txt=second"
                                                    + " contents"),
                    "The page could not read both selected files in order");
            upload = server.receivedFileUpload.get();
            require(
                    hasUpload(upload, "first.txt", "first contents")
                            && hasUpload(upload, "second.txt", "second contents"),
                    "The multipart request did not contain both selected files");

            tapFixtureRow(session, 2);
            var capture = awaitFileChooser(events, 2);
            require(
                    capture.capture() && capture.acceptedTypes().contains("image/*"),
                    "Capture preference or MIME type was lost: " + capture);
            navigate(
                    session,
                    server,
                    "first",
                    () -> session.navigate(request(server.url("first"), null)));
            main(
                    () ->
                            require(
                                    events.canceled.equals(Collections.singletonList(capture)),
                                    "Navigation did not cancel the picker"));
            navigate(
                    session, server, path, () -> session.navigate(request(server.url(path), null)));

            tapFixtureRow(session, 0);
            var replacement = awaitFileChooser(events, 3);
            main(
                    () -> {
                        capture.respond(Collections.singletonList(secondUri));
                        replacement.respond(Collections.singletonList(firstUri));
                    });
            await(
                    () -> pageTitle(session).equals("one:first.txt=first contents"),
                    "The new file picker did not receive its own result");
        } finally {
            main(
                    () -> {
                        session.close();
                        activity.finish();
                    });
        }
    }

    private static boolean hasUpload(String request, String filename, String contents) {
        return request.contains("filename=\"" + filename + "\"") && request.contains(contents);
    }

    private PageFileChooserRequest awaitFileChooser(FileChooserEvents events, int index)
            throws Exception {
        await(
                () -> events.requests.size() > index,
                "File input " + index + " did not open its chooser");
        return main(() -> events.requests.get(index));
    }

    private void tapFixtureRow(PageSession session, int row) throws Exception {
        pressFixtureRow(session, row, 0);
    }

    private void pressFixtureRow(PageSession session, int row, long holdMillis) throws Exception {
        var ready = new CountDownLatch(1);
        main(
                () ->
                        ((WebView) session.getSurface())
                                .postVisualStateCallback(
                                        row,
                                        new WebView.VisualStateCallback() {
                                            @Override
                                            public void onComplete(long requestId) {
                                                ready.countDown();
                                            }
                                        }));
        require(ready.await(5, TimeUnit.SECONDS), "Fixture row could not be drawn");
        float[] screen =
                main(
                        () -> {
                            View view = session.getSurface();
                            int[] origin = new int[2];
                            view.getLocationOnScreen(origin);
                            float density = view.getResources().getDisplayMetrics().density;
                            return new float[] {
                                origin[0] + 45f * density, origin[1] + (118f + row * 60) * density
                            };
                        });
        long start = SystemClock.uptimeMillis();
        var down =
                MotionEvent.obtain(start, start, MotionEvent.ACTION_DOWN, screen[0], screen[1], 0);
        try {
            mInstrumentation.sendPointerSync(down);
            if (holdMillis > 0) SystemClock.sleep(holdMillis);
            var up = MotionEvent.obtain(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
                    screen[0], screen[1], 0);
            try {
                mInstrumentation.sendPointerSync(up);
            } finally {
                up.recycle();
            }
        } finally {
            down.recycle();
        }
    }

    private void checkPermissionSettings(
            FixtureServer server, boolean namedProfiles, boolean restart) throws Exception {
        String profile = namedProfiles ? PERMISSION_PROFILE : null;
        String origin = "http://127.0.0.1:" + server.port();
        var events = new PermissionEvents();
        var context = mInstrumentation.getTargetContext();
        var store = WebViewSitePermissions.persistent(context, profile);
        var session = createSession(profile, events, store);
        try {
            main(() -> session.prepareNewPage(false, false).attach());
            navigate(
                    session,
                    server,
                    "plain",
                    () -> session.navigate(request(server.url("plain"), null)));
            if (restart) {
                require(
                        main(
                                        () ->
                                                session.getPagePermissionSettings()
                                                        .decisions()
                                                        .get(Kind.LOCATION))
                                == Decision.BLOCK,
                        "Regular site block was lost after process restart");
                requestLocation(session);
                await(
                        () -> pageTitle(session).equals("blocked"),
                        "Remembered location block was ignored");
                main(
                        () -> {
                            require(events.started.isEmpty(), "A remembered block reprompted");
                            require(
                                    !session.resetPagePermissionSettings("https://example.test"),
                                    "Reset accepted an unrelated origin");
                            require(
                                    session.resetPagePermissionSettings(origin),
                                    "Permission reset rejected the visible origin");
                            require(
                                    session.getPagePermissionSettings().decisions().isEmpty(),
                                    "Reset left a stored decision");
                        });
                return;
            }

            main(
                    () ->
                            require(
                                    session.resetPagePermissionSettings(origin),
                                    "Could not reset fixture permissions"));
            requestLocation(session);
            await(
                    () -> events.started.size() == 1,
                    "Location permission request did not reach the host");
            var stale = main(() -> events.started.get(0));
            require(
                    stale.getOrigin().equals(origin)
                            && stale.getTopLevelOrigin().equals(origin)
                            && stale.getKinds().equals(EnumSet.of(Kind.LOCATION)),
                    "Location permission origin or kind differs");
            navigate(
                    session,
                    server,
                    "second",
                    () -> session.navigate(request(server.url("second"), null)));
            await(
                    () -> events.canceled.contains(stale),
                    "Navigation did not cancel the pending prompt");
            requestLocation(session);
            await(() -> events.started.size() == 2, "The next document did not get a prompt");
            main(
                    () -> {
                        stale.respond(Decision.ALLOW);
                        require(
                                session.getPagePermissionSettings().decisions().isEmpty(),
                                "Stale approval reached the replacement prompt");
                        events.started.get(1).respond(Decision.BLOCK);
                    });
            await(
                    () -> pageTitle(session).equals("blocked"),
                    "Location block did not reach the webpage");
            require(
                    main(() -> session.getPagePermissionSettings().decisions().get(Kind.LOCATION))
                            == Decision.BLOCK,
                    "Explicit location block was not stored");

            checkMediaPermission(session, events);
            main(() -> checkMediaPermissionMapping(session, store, origin, events));

            String privateProfile = namedProfiles ? PRIVATE_PERMISSION_PROFILE : null;
            var privateEvents = new PermissionEvents();
            var privateSession =
                    createSession(
                            privateProfile,
                            privateEvents,
                            WebViewSitePermissions.inMemory(privateProfile));
            try {
                main(() -> privateSession.prepareNewPage(false, false).attach());
                navigate(
                        privateSession,
                        server,
                        "plain",
                        () -> privateSession.navigate(request(server.url("plain"), null)));
                require(
                        main(
                                () ->
                                        privateSession
                                                .getPagePermissionSettings()
                                                .decisions()
                                                .isEmpty()),
                        "Regular policy leaked into private storage");
                requestLocation(privateSession);
                await(
                        () -> privateEvents.started.size() == 1,
                        "The private page did not get its own prompt");
                main(() -> privateEvents.started.get(0).respond(Decision.DISMISS));
                await(
                        () -> pageTitle(privateSession).equals("blocked"),
                        "Private prompt did not close");
                require(
                        main(
                                () ->
                                        privateSession
                                                .getPagePermissionSettings()
                                                .decisions()
                                                .isEmpty()),
                        "Dismissal created a persistent decision");
            } finally {
                main(privateSession::close);
            }
        } finally {
            main(session::close);
        }
    }

    private void requestLocation(WebViewPageSession session) throws Exception {
        main(
                () ->
                        ((WebView) session.getSurface())
                                .evaluateJavascript(
                                        "document.title='asking';navigator.geolocation.getCurrentPosition("
                                            + "()=>document.title='allowed',()=>document.title='blocked');",
                                        null));
    }

    private static String pageTitle(WebViewPageSession session) {
        return String.valueOf(session.getPageTitle());
    }

    private void checkMediaPermission(WebViewPageSession session, PermissionEvents events)
            throws Exception {
        int initial = main(() -> events.started.size());
        main(
                () ->
                        ((WebView) session.getSurface())
                                .evaluateJavascript(
                                        "document.title='asking for media';"
                                            + "navigator.mediaDevices.getUserMedia({video:true,audio:true})"
                                            + ".then(stream=>{stream.getTracks().forEach(track=>track.stop());"
                                            + "document.title='media:allowed';},"
                                            + "error=>document.title='media:'+error.name);",
                                        null));
        await(
                () ->
                        events.started.size() == initial + 1
                                || pageTitle(session).startsWith("media:"),
                "The media request did not reach the host");
        main(
                () -> {
                    require(
                            events.started.size() == initial + 1,
                            "Camera and microphone request ended before the prompt: "
                                    + pageTitle(session));
                    var prompt = events.started.get(initial);
                    require(
                            prompt.getKinds().equals(EnumSet.of(Kind.CAMERA, Kind.MICROPHONE)),
                            "Provider did not request the camera and microphone");
                    prompt.respond(Decision.DISMISS);
                });
        await(
                () -> pageTitle(session).equals("media:NotAllowedError"),
                "Media permission denial did not reach the page");
    }

    private static void checkMediaPermissionMapping(
            WebViewPageSession session,
            WebViewSitePermissions store,
            String origin,
            PermissionEvents events) {
        var client = ((WebView) session.getSurface()).getWebChromeClient();
        var unknown =
                new MediaRequest(origin, PermissionRequest.RESOURCE_VIDEO_CAPTURE, "unsupported");
        int initial = events.started.size();
        client.onPermissionRequest(unknown);
        require(
                unknown.denied && events.started.size() == initial,
                "Unknown media capability was sent to the prompt");
        var media =
                new MediaRequest(
                        origin,
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE,
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE);
        client.onPermissionRequest(media);
        var request = events.started.get(initial);
        require(
                request.getKinds().equals(EnumSet.of(Kind.CAMERA, Kind.MICROPHONE)),
                "Media capabilities were not mapped individually");
        request.respond(Decision.ALLOW_ONCE);
        require(
                Arrays.equals(media.granted, media.resources),
                "The media allow list differs from the requested resources");
        var decisions = session.getPagePermissionSettings().decisions();
        for (Kind kind : request.getKinds()) {
            require(decisions.get(kind) == Decision.ALLOW_ONCE, "One-time media grant is missing");
            require(store.getDecision(origin, origin, kind) == null, "Media grant was persisted");
        }
    }

    private static final class MediaRequest extends PermissionRequest {
        final Uri origin;
        final String[] resources;
        String[] granted;
        boolean denied;

        MediaRequest(String origin, String... resources) {
            this.origin = Uri.parse(origin);
            this.resources = resources;
        }

        @Override
        public Uri getOrigin() {
            return origin;
        }

        @Override
        public String[] getResources() {
            return resources;
        }

        @Override
        public void grant(String[] resources) {
            granted = resources;
        }

        @Override
        public void deny() {
            denied = true;
        }
    }

    private static final class PermissionEvents implements PageLoadObserver {
        final List<PagePermissionRequest> started = new ArrayList<>();
        final List<PagePermissionRequest> canceled = new ArrayList<>();

        @Override
        public void onPagePermissionRequested(PagePermissionRequest request) {
            started.add(request);
        }

        @Override
        public void onPagePermissionRequestCanceled(PagePermissionRequest request) {
            canceled.add(request);
        }
    }

    private void checkSecurityState(FixtureServer cleartext) throws Exception {
        var events = new LoadEvents();
        var session = createSession(null, events);
        var tlsFixture = createTlsFixture();
        try (var tls = new FixtureServer(tlsFixture.socket(), "https", 0)) {
            main(() -> session.prepareNewPage(false, true).attach());
            navigate(
                    session,
                    cleartext,
                    "plain",
                    () -> session.navigate(request(cleartext.url("plain"), null)));
            require(
                    main(session::getSecurityLevel) == ConnectionSecurityLevel.NONE,
                    "HTTP loopback has unexpected connection state");
            require(main(session::getPageCertificateChain) == null, "HTTP exposed a certificate");

            navigate(
                    session,
                    tls,
                    "trusted",
                    () -> session.navigate(request(tls.url("trusted"), null)));
            await(
                    () ->
                            session.getSecurityLevel() == ConnectionSecurityLevel.SECURE
                                    && events.securityChanges > 0,
                    "Trusted HTTPS did not publish a secure state");
            byte[][] expectedChain = {tlsFixture.certificate()};
            require(
                    Arrays.deepEquals(main(session::getPageCertificateChain), expectedChain),
                    "WebView certificate differs from the committed page's leaf DER");
            require(
                    main(() -> ((WebView) session.getSurface()).getSettings().getMixedContentMode())
                            == WebSettings.MIXED_CONTENT_NEVER_ALLOW,
                    "Trusted HTTPS can load mixed content");

            String rejectedUrl = "https://localhost:" + tls.port() + "/rejected";
            require(
                    main(() -> !events.sequence.contains("fail " + rejectedUrl)),
                    "A TLS subframe error was reported as a primary failure");
            main(() -> session.navigate(request(rejectedUrl, null)));
            try {
                await(
                        () ->
                                events.sequence.contains("fail " + rejectedUrl)
                                        && !session.hasPendingNonNtpNavigation()
                                        && events.finished.stream()
                                                .anyMatch(
                                                        event ->
                                                                rejectedUrl.equals(event.url())
                                                                        && event.failed()),
                        "Certificate failure did not end the navigation");
            } catch (AssertionError failure) {
                throw new AssertionError(
                        main(
                                () ->
                                        "Certificate state "
                                                + session.getSecurityLevel()
                                                + " at "
                                                + ((WebView) session.getSurface()).getUrl()
                                                + ", load events "
                                                + events.sequence
                                                + ", navigation events "
                                                + events.finished),
                        failure);
            }
            require(
                    !tls.receivedRejectedRequest.get(),
                    "Rejected TLS request reached the HTTP handler");
            main(
                    () -> {
                        String currentUrl = ((WebView) session.getSurface()).getUrl();
                        if (rejectedUrl.equals(currentUrl)) {
                            boolean rejectedPageCommitted =
                                    events.finished.stream()
                                            .anyMatch(
                                                    event ->
                                                            rejectedUrl.equals(event.url())
                                                                    && event.committed());
                            require(
                                    session.getSecurityLevel()
                                            == (rejectedPageCommitted
                                                    ? ConnectionSecurityLevel.DANGEROUS
                                                    : ConnectionSecurityLevel.NONE),
                                    "Rejected navigation was given an unsafe security state");
                            require(
                                    session.getPageCertificateChain() == null,
                                    "Error page exposed a certificate");
                        } else {
                            require(
                                    tls.url("trusted").equals(currentUrl)
                                            && session.getSecurityLevel()
                                                    == ConnectionSecurityLevel.SECURE,
                                    "Rejected navigation changed the visible page's security"
                                            + " state");
                            require(
                                    Arrays.deepEquals(
                                            session.getPageCertificateChain(), expectedChain),
                                    "Rejected navigation replaced the visible page's certificate");
                        }
                    });

            navigate(
                    session,
                    cleartext,
                    "plain",
                    () -> session.navigate(request(cleartext.url("plain"), null)));
            await(
                    () -> session.getSecurityLevel() == ConnectionSecurityLevel.NONE,
                    "TLS security state leaked into a subsequent page");
            require(
                    main(session::getPageCertificateChain) == null,
                    "Previous page certificate leaked");
            main(() -> session.navigate(request("data:text/html,example", null)));
            await(
                    () -> session.getSecurityLevel() == ConnectionSecurityLevel.WARNING,
                    "Data navigation did not get a connection warning");
        } finally {
            main(session::close);
        }
    }

    private record TlsFixture(ServerSocket socket, byte[] certificate) {}

    private TlsFixture createTlsFixture() throws Exception {
        char[] password = "vium-loopback-fixture".toCharArray();
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (var fixture =
                mInstrumentation.getContext().getAssets().open("vium_loopback_tls.p12")) {
            keyStore.load(fixture, password);
        }
        var keyManager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManager.init(keyStore, password);
        var tls = SSLContext.getInstance("TLS");
        tls.init(keyManager.getKeyManagers(), null, null);
        return new TlsFixture(
                tls.getServerSocketFactory().createServerSocket(),
                keyStore.getCertificate("vium-loopback").getEncoded());
    }

    private void checkLoadEvents(FixtureServer server) throws Exception {
        var events = new LoadEvents();
        var session = createSession(null, events);
        String firstUrl = server.url("withiframe");
        String failedUrl = server.url("disconnect");
        String slowUrl = server.url("slow");
        try {
            main(() -> session.prepareNewPage(false, true).attach());
            navigate(
                    session, server, "withiframe", () -> session.navigate(request(firstUrl, null)));
            await(() -> events.sequence.contains("idle"), "Successful navigation did not stop");
            await(() -> events.finished.size() == 1, "Primary navigation did not finish");
            main(
                    () ->
                            ((WebView) session.getSurface())
                                    .evaluateJavascript(
                                            "document.title = 'updated'; location.hash ="
                                                    + " 'section';",
                                            null));
            await(
                    () ->
                            events.titles.contains("updated")
                                    && events.finished.size() >= 2
                                    && (firstUrl + "#section")
                                            .equals(((WebView) session.getSurface()).getUrl()),
                    "Same-document change did not update title and URL");
            main(
                    () -> {
                        require(
                                events.sequence.equals(
                                        Arrays.asList(
                                                "busy",
                                                "start " + firstUrl,
                                                "finish " + firstUrl,
                                                "idle")),
                                "Main page or related iframe events differ: " + events.sequence);
                        require(events.progressReceived, "Page progress was not reported");
                        require(
                                firstUrl.equals(events.titleUrls.get("withiframe")),
                                "Document title was not associated with its URL");
                        require("updated".equals(session.getPageTitle()), "Session title differs");
                        require(
                                events.started.equals(
                                        Arrays.asList(
                                                navigation(firstUrl, false, false, false, false),
                                                navigation(
                                                        firstUrl + "#section",
                                                        true,
                                                        false,
                                                        false,
                                                        false))),
                                "Primary navigation starts differ: " + events.started);
                        require(
                                events.finished.equals(
                                        Arrays.asList(
                                                navigation(firstUrl, false, true, false, false),
                                                navigation(
                                                        firstUrl + "#section",
                                                        true,
                                                        true,
                                                        false,
                                                        false))),
                                "Primary navigation commits differ: " + events.finished);
                        events.sequence.clear();
                        events.finished.clear();
                        session.navigate(request(failedUrl, null));
                    });
            await(() -> events.sequence.contains("idle"), "Failed navigation did not stop");
            await(() -> events.finished.size() >= 1, "Failed primary navigation did not finish");
            main(
                    () -> {
                        require(
                                events.sequence.equals(
                                        Arrays.asList(
                                                "busy",
                                                "start " + failedUrl,
                                                "fail " + failedUrl,
                                                "idle")),
                                "Failed navigation events differ: " + events.sequence);
                        require(
                                events.finished.size() == 1
                                        && events.finished.get(0).failed()
                                        && events.finished.get(0).committed()
                                        && events.finished.get(0).errorPage()
                                        && !events.finished.get(0).sameDocument()
                                        && failedUrl.equals(events.finished.get(0).url()),
                                "Failed primary navigation differs: " + events.finished);
                        events.sequence.clear();
                        session.navigate(request(slowUrl, null));
                    });
            await(() -> events.sequence.contains("start " + slowUrl), "Slow page did not start");
            main(session::stopLoading);
            server.releaseSlowPage.countDown();
            navigate(
                    session,
                    server,
                    "first",
                    () -> session.navigate(request(server.url("redirect"), null)));
            await(() -> events.sequence.size() >= 7, "Navigation after stop did not settle");
            String redirectedUrl = server.url("first");
            main(
                    () ->
                            require(
                                    events.sequence.equals(
                                            Arrays.asList(
                                                    "busy",
                                                    "start " + slowUrl,
                                                    "idle",
                                                    "busy",
                                                    "start " + redirectedUrl,
                                                    "finish " + redirectedUrl,
                                                    "idle")),
                                    "Events after stop and redirect differ: " + events.sequence));
            var redirected = navigation(redirectedUrl, false, true, false, false);
            await(
                    () -> events.finished.contains(redirected),
                    "Redirect destination did not commit");
            String secondUrl = server.url("second");
            navigate(session, server, "second", () -> session.navigate(request(secondUrl, null)));
            navigate(session, server, "first", session::goBack);
            var backward = navigation(redirectedUrl, false, true, true, false);
            await(() -> events.finished.contains(backward), "Backward navigation did not commit");
            navigate(session, server, "second", session::goForward);
            var forward = navigation(secondUrl, false, true, false, true);
            await(() -> events.finished.contains(forward), "Forward navigation did not commit");
            String stateUrl = server.url("state");
            main(
                    () ->
                            ((WebView) session.getSurface())
                                    .evaluateJavascript(
                                            "history.pushState({}, '', 'state');", null));
            var state = navigation(stateUrl, true, true, false, false);
            await(() -> events.finished.contains(state), "History API navigation did not commit");
            if (WebViewFeature.isFeatureSupported(WebViewFeature.NAVIGATION_LISTENER)) {
                String emptyUrl = server.url("nobody");
                main(() -> session.navigate(request(emptyUrl, null)));
                await(
                        () ->
                                events.finished.stream()
                                                .anyMatch(
                                                        event ->
                                                                emptyUrl.equals(event.url())
                                                                        && !event.committed())
                                        && !session.hasPendingNonNtpNavigation(),
                        "No-content response left a pending navigation");
                require(
                        stateUrl.equals(main(() -> ((WebView) session.getSurface()).getUrl())),
                        "No-content response changed the current document");
            }
        } finally {
            server.releaseSlowPage.countDown();
            main(session::close);
        }
    }

    private static PrimaryPageNavigation navigation(
            String url, boolean sameDocument, boolean committed, boolean back, boolean forward) {
        return new PrimaryPageNavigation(url, sameDocument, committed, false, false, back, forward);
    }

    private static final class LoadEvents implements PageLoadObserver {
        final List<String> sequence = new ArrayList<>();
        final List<String> titles = new ArrayList<>();
        final Map<String, String> titleUrls = new HashMap<>();
        final List<PrimaryPageNavigation> started = new ArrayList<>();
        final List<PrimaryPageNavigation> finished = new ArrayList<>();
        boolean progressReceived;
        int securityChanges;

        @Override
        public void onLoadStarted(boolean toDifferentDocument) {
            require(toDifferentDocument, "Unexpected same-document load state");
            sequence.add("busy");
        }

        @Override
        public void onLoadStopped() {
            sequence.add("idle");
        }

        @Override
        public void onPageLoadStarted(String url) {
            sequence.add("start " + url);
        }

        @Override
        public void onPageLoadFinished(String url) {
            sequence.add("finish " + url);
        }

        @Override
        public void onPageLoadFailed(String url) {
            sequence.add("fail " + url);
        }

        @Override
        public void onPageLoadProgressChanged(float progress) {
            require(progress >= 0f && progress <= 1f, "Progress was outside the valid range");
            progressReceived |= progress > 0f;
        }

        @Override
        public void onPageTitleChanged(String url, String title) {
            titles.add(title);
            if (url != null) titleUrls.put(title, url);
        }

        @Override
        public void onPrimaryNavigationStarted(PrimaryPageNavigation navigation) {
            started.add(navigation);
        }

        @Override
        public void onPrimaryNavigationFinished(PrimaryPageNavigation navigation) {
            finished.add(navigation);
        }

        @Override
        public void onPageSecurityStateChanged() {
            securityChanges++;
        }
    }

    private SavedPageState capture(FixtureServer server, boolean namedProfiles, Bundle results)
            throws Exception {
        WebViewPageSession session = createSession(namedProfiles ? REGULAR_PROFILE : null);
        try {
            main(
                    () -> {
                        var page = session.prepareNewPage(false, true);
                        page.setViewportSize(420, 740);
                        page.attach();
                        require(session.hasHostWindow(), "WebView not attached to its host");
                        require(
                                session.getSurface().getWidth() == 420,
                                "Prepared viewport lost during attach");
                        session.setVisibility(PageVisibility.HIDDEN);
                        require(
                                session.getSurface().getVisibility() == View.INVISIBLE,
                                "Hidden view still displayed");
                        session.setVisibility(PageVisibility.VISIBLE);
                        if (namedProfiles) {
                            require(
                                    REGULAR_PROFILE.equals(
                                            WebViewCompat.getProfile((WebView) session.getSurface())
                                                    .getName()),
                                    "WebView attached to the wrong profile");
                        }
                    });
            if (namedProfiles) results.putString("webview_page_session_named_profile", "passed");
            navigate(
                    session,
                    server,
                    "first",
                    () -> session.navigate(request(server.url("first"), null)));
            navigate(
                    session,
                    server,
                    "second",
                    () -> session.navigate(request(server.url("second"), null)));
            var deferred = main(() -> session.deferNavigation(request(server.url("third"), null)));
            navigate(session, server, "third", () -> session.loadPendingNavigation(deferred));
            navigate(session, server, "second", session::goBack);
            return main(
                    () -> {
                        require(
                                session.canGoBack() && session.canGoForward(),
                                "Back or forward unavailable");
                        var surface = session.getSurface();
                        require(
                                session.detachFromHostWindow() && !session.hasHostWindow(),
                                "WebView still in old host");
                        session.setWindowContext(mInstrumentation.getTargetContext());
                        require(
                                session.hasHostWindow() && surface.getParent() == null,
                                "Host assignment waited for insertion into the view hierarchy");
                        new FrameLayout(mInstrumentation.getTargetContext()).addView(surface);
                        require(
                                session.hasHostWindow() && session.getSurface() == surface,
                                "Reparenting replaced the page");
                        require(
                                server.url("first").equals(session.getPreviousNavigationUrl()),
                                "Wrong previous URL");
                        var history = session.getNavigationHistory();
                        require(
                                history.equals(
                                        new PageHistory(
                                                1,
                                                Arrays.asList(
                                                        server.url("first"),
                                                        server.url("second"),
                                                        server.url("third")))),
                                "Unexpected WebView history");
                        var saved = session.capturePageState(null);
                        require(
                                saved != null && "second".equals(saved.getDisplayTitleFromState()),
                                "Title not captured");
                        require(
                                server.url("second").equals(saved.getVirtualUrlFromState()),
                                "Current URL not captured");
                        return saved;
                    });
        } finally {
            main(session::close);
        }
    }

    private SavedPageState checkBrowserPages(FixtureServer server) throws Exception {
        var events = new LoadEvents();
        var session = createSession(null, events);
        try {
            main(
                    () -> {
                        session.setBrowserPageResolver(
                                url -> NTP.equals(url) || BOOKMARKS.equals(url), NTP::equals);
                        session.prepareNewPage(false, false).attach();
                        require(session.canNavigate(request(NTP, null)), "The NTP was not routed");
                        require(
                                !session.canNavigate(
                                        request("data:text/html;vium-page=foreign,", null)),
                                "A caller could load a reserved browser page marker");
                        require(
                                !session.canNavigate(
                                        new NavigationRequest(
                                                NTP, 0, 0, "X-Browser: data", null, false)),
                                "An internal page accepted a network header");
                        session.navigate(request(NTP, null));
                        require(
                                !session.hasPendingNonNtpNavigation(),
                                "The NTP was counted as a web load");
                    });
            awaitBrowserPage(events, NTP);
            main(() -> session.setBrowserPageValue("FeedSavedInstanceState", NTP_ENTRY_STATE));
            require(
                    main(() -> session.getNavigationHistory().urls().equals(List.of(NTP))),
                    "The NTP was not the initial history entry");
            var origin = new CompletableFuture<String>();
            main(
                    () ->
                            ((WebView) session.getSurface())
                                    .evaluateJavascript("window.origin", origin::complete));
            require(
                    "\"null\"".equals(origin.get(5, TimeUnit.SECONDS)),
                    "The browser page marker inherited a web origin");
            navigate(
                    session,
                    server,
                    "first",
                    () -> session.navigate(request(server.url("first"), null)));
            require(
                    main(
                            () ->
                                    events.finished.getLast().committed()
                                            && !events.finished.getLast().browserPage()),
                    "A regular web page was presented as a browser page");
            require(
                    main(() -> session.getBrowserPageValue("FeedSavedInstanceState")) == null,
                    "A web page inherited the NTP entry data");

            main(() -> session.navigate(request(BOOKMARKS, null)));
            awaitBrowserPage(events, BOOKMARKS);
            require(
                    main(() -> session.getBrowserPageValue("FeedSavedInstanceState")) == null,
                    "Bookmarks inherited the NTP entry data");
            navigate(session, server, "first", session::goBack);
            main(session::goBack);
            awaitBrowserPage(events, NTP);
            require(
                    NTP_ENTRY_STATE.equals(
                            main(() -> session.getBrowserPageValue("FeedSavedInstanceState"))),
                    "Back navigation lost the NTP entry data");
            navigate(session, server, "first", session::goForward);
            main(session::goForward);
            awaitBrowserPage(events, BOOKMARKS);
            var state =
                    main(
                            () -> {
                                require(
                                        session.getNavigationHistory()
                                                .equals(
                                                        new PageHistory(
                                                                2,
                                                                List.of(
                                                                        NTP,
                                                                        server.url("first"),
                                                                        BOOKMARKS))),
                                        "Browser pages changed the history order");
                                session.setBrowserPageTitle(BOOKMARKS, "Bookmarks");
                                return session.capturePageState(null);
                            });
            require(
                    state != null
                            && state.version() == 2
                            && BOOKMARKS.equals(state.getVirtualUrlFromState())
                            && "Bookmarks".equals(state.getDisplayTitleFromState()),
                    "The browser URL or title was missing from saved state");
            return state;
        } finally {
            main(session::close);
        }
    }

    private void checkRestoredBrowserPages(FixtureServer server, SavedPageState saved)
            throws Exception {
        var events = new LoadEvents();
        var session = createSession(null, events);
        try {
            var decoded = mCodec.decode(saved.buffer(), saved.format(), saved.version());
            require(decoded != null, "Browser history state could not be decoded");
            main(
                    () -> {
                        session.setBrowserPageResolver(
                                url -> NTP.equals(url) || BOOKMARKS.equals(url), NTP::equals);
                        var restored = session.prepareRestoredPage(decoded, false, false);
                        require(restored != null, "Browser history could not be restored");
                        restored.attach();
                    });
            awaitBrowserPage(events, BOOKMARKS);
            navigate(session, server, "first", session::goBack);
            main(session::goBack);
            awaitBrowserPage(events, NTP);
            require(
                    NTP_ENTRY_STATE.equals(
                            main(() -> session.getBrowserPageValue("FeedSavedInstanceState"))),
                    "Restoring browser history lost the NTP entry data");
            require(
                    main(
                            () ->
                                    session.getNavigationHistory()
                                            .equals(
                                                    new PageHistory(
                                                            0,
                                                            List.of(
                                                                    NTP,
                                                                    server.url("first"),
                                                                    BOOKMARKS)))),
                    "Restoring browser history lost its application URLs");
        } finally {
            main(session::close);
        }
    }

    private void awaitBrowserPage(LoadEvents events, String url) throws Exception {
        await(
                () ->
                        !events.finished.isEmpty()
                                && url.equals(events.finished.getLast().url())
                                && events.finished.getLast().browserPage()
                                && events.finished.getLast().committed(),
                "Browser page did not commit: " + url);
    }

    private void checkUrlOnlyRestore(FixtureServer server, boolean namedProfiles) throws Exception {
        var session = createSession(namedProfiles ? REGULAR_PROFILE : null);
        try {
            String url = server.url("first");
            var decoded =
                    main(
                            () -> {
                                var saved = session.createUrlRestoreState(url);
                                require(saved != null, "URL-only state could not be created");
                                require(!session.hasPage(), "URL-only state created a surface");
                                return mCodec.decode(
                                        saved.buffer(), saved.format(), saved.version());
                            });
            require(
                    decoded != null && url.equals(decoded.getVirtualUrlFromState()),
                    "URL-only state did not survive decoding");
            if (namedProfiles) {
                var other = createSession(PRIVATE_PROFILE);
                try {
                    require(
                            main(() -> other.prepareRestoredPage(decoded, true, true)) == null,
                            "URL-only state crossed profile boundaries");
                } finally {
                    main(other::close);
                }
            }
            navigate(
                    session,
                    server,
                    "first",
                    () -> {
                        var prepared = session.prepareRestoredPage(decoded, false, true);
                        require(prepared != null, "URL-only state could not be prepared");
                        prepared.attach();
                    });
            require(
                    main(() -> session.getNavigationHistory().urls().equals(List.of(url))),
                    "URL-only state did not create one history entry");
        } finally {
            main(session::close);
        }
    }

    private void checkRestored(FixtureServer server, SavedPageState decoded, boolean namedProfiles)
            throws Exception {
        WebViewPageSession session = createSession(namedProfiles ? REGULAR_PROFILE : null);
        try {
            if (namedProfiles) {
                WebViewPageSession wrong = createSession(PRIVATE_PROFILE);
                try {
                    main(
                            () -> {
                                require(
                                        wrong.prepareRestoredPage(decoded, false, true) == null,
                                        "History exposed to another profile");
                                wrong.prepareNewPage(true, false).attach();
                                require(
                                        PRIVATE_PROFILE.equals(
                                                WebViewCompat.getProfile(
                                                                (WebView) wrong.getSurface())
                                                        .getName()),
                                        "Private page did not receive its distinct profile");
                                require(
                                        !wrong.loadRestoreFallback("chrome://settings/"),
                                        "Browser-owned URL was loaded into WebView");
                            });
                    navigate(
                            wrong,
                            server,
                            "first",
                            () ->
                                    require(
                                            wrong.loadRestoreFallback(server.url("first")),
                                            "A recoverable URL was refused"));
                    main(
                            () ->
                                    require(
                                            wrong.getNavigationHistory().urls().size() == 1,
                                            "URL recovery imported the other profile's history"));
                } finally {
                    main(wrong::close);
                }
            }
            main(
                    () -> {
                        var restored = session.prepareRestoredPage(decoded, false, true);
                        require(restored != null, "Provider refused saved WebView history");
                        restored.attach();
                        require(
                                session.getNavigationHistory().currentIndex() == 1,
                                "Middle history entry lost");
                        require(
                                session.canGoBack() && session.canGoForward(),
                                "Restored history is not traversable");
                    });
            WebViewPageSession copy = createSession(namedProfiles ? REGULAR_PROFILE : null);
            try {
                main(
                        () -> {
                            copy.copyNavigationHistoryFrom(session);
                            require(
                                    session.getNavigationHistory()
                                            .equals(copy.getNavigationHistory()),
                                    "Duplicated tab history is different");
                        });
                navigate(copy, server, "first", copy::goBack);
                require(
                        main(() -> session.getNavigationHistory().currentIndex()) == 1,
                        "Navigating the duplicate changed the source tab");
            } finally {
                main(copy::close);
            }
            navigate(session, server, "first", session::goBack);
            navigate(session, server, "second", session::goForward);
            navigate(session, server, "third", () -> session.goToNavigationIndex(2));
            main(
                    () -> {
                        var removed = new AtomicBoolean();
                        session.discard(() -> removed.set(true));
                        require(
                                removed.get() && !session.hasPage() && session.needsReload(),
                                "Discard failed");
                        session.loadIfNecessary();
                        require(
                                session.hasPage()
                                        && session.getNavigationHistory().currentIndex() == 2,
                                "Discarded history was not restored");
                    });
            navigate(session, server, "second", session::goBack);

            var pendingState =
                    main(
                            () -> {
                                var deferred =
                                        session.deferNavigation(
                                                request(server.url("queued"), null));
                                var state =
                                        session.appendPendingNavigation(
                                                decoded, deferred, "queued");
                                require(
                                        state != null
                                                && server.url("queued")
                                                        .equals(state.getVirtualUrlFromState()),
                                        "Deferred navigation missing from snapshot");
                                deferred.discard();
                                require(
                                        session.appendPendingNavigation(decoded, deferred, null)
                                                == null,
                                        "Discarded navigation was persisted");
                                return mCodec.decode(
                                        state.buffer(), mCodec.getFormat(state), state.version());
                            });
            require(pendingState != null, "Deferred navigation could not be decoded");
            navigate(
                    session,
                    server,
                    "queued",
                    () -> {
                        var prepared = session.prepareRestoredPage(pendingState, false, true);
                        require(prepared != null, "Pending history could not be restored");
                        prepared.attach();
                    });
            navigate(
                    session,
                    server,
                    "form",
                    () ->
                            session.navigate(
                                    new NavigationRequest(
                                            server.url("form"),
                                            0,
                                            0,
                                            "Content-Type: application/x-www-form-urlencoded",
                                            "field=value".getBytes(StandardCharsets.US_ASCII),
                                            false)));
            require(server.receivedFormPost.get(), "Form navigation did not use POST");
            require(
                    "application/x-www-form-urlencoded"
                            .equals(server.receivedFormContentType.get()),
                    "WebView changed the form media type");
            main(
                    () -> {
                        try {
                            session.navigate(
                                    new NavigationRequest(
                                            server.url("guard"),
                                            0,
                                            0,
                                            "X-Vium-Check: protected",
                                            null,
                                            true));
                            throw new AssertionError(
                                    "Unsupported redirect-header policy was accepted");
                        } catch (UnsupportedOperationException expected) {
                            require(
                                    server.url("form")
                                            .equals(((WebView) session.getSurface()).getUrl()),
                                    "A rejected navigation replaced the current page");
                        }
                    });
        } finally {
            main(session::close);
        }
    }

    private WebViewPageSession createSession(String profile) throws Exception {
        return createSession(profile, new PageLoadObserver() {});
    }

    private WebViewPageSession createSession(String profile, PageLoadObserver loadObserver)
            throws Exception {
        return createSession(profile, loadObserver, WebViewSitePermissions.inMemory(profile));
    }

    private WebViewPageSession createSession(
            String profile, PageLoadObserver loadObserver, WebViewSitePermissions permissions)
            throws Exception {
        return main(
                () -> {
                    var host = new FrameLayout(mInstrumentation.getTargetContext());
                    return new WebViewPageSession(
                            mInstrumentation.getTargetContext(),
                            profile,
                            view -> {
                                host.removeAllViews();
                                if (view != null) host.addView(view);
                            },
                            loadObserver,
                            permissions);
                });
    }

    private static NavigationRequest request(String url, byte[] body) {
        return new NavigationRequest(url, 0, 0, null, body, true);
    }

    private void navigate(
            WebViewPageSession session, FixtureServer server, String path, Runnable action)
            throws Exception {
        main(action);
        long end = SystemClock.elapsedRealtime() + 15_000;
        String url = server.url(path);
        do {
            if (main(
                    () -> {
                        WebView view = (WebView) session.getSurface();
                        return view != null
                                && url.equals(view.getUrl())
                                && path.equals(view.getTitle())
                                && session.getLoadProgress() == 1f
                                && !session.hasPendingNonNtpNavigation();
                    })) return;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < end);
        String state =
                main(
                        () -> {
                            WebView view = (WebView) session.getSurface();
                            return view == null
                                    ? "no view"
                                    : view.getUrl()
                                            + " / "
                                            + view.getTitle()
                                            + " / "
                                            + view.getProgress()
                                            + " / pending="
                                            + session.hasPendingNonNtpNavigation();
                        });
        throw new AssertionError("Navigation did not finish for " + path + ": " + state);
    }

    private AtomicFile file() {
        return new AtomicFile(
                new File(mInstrumentation.getTargetContext().getFilesDir(), "page-session.bin"));
    }

    private AtomicFile browserPageFile() {
        return new AtomicFile(
                new File(
                        mInstrumentation.getTargetContext().getFilesDir(),
                        "browser-page-session.bin"));
    }

    private void writeState(AtomicFile file, int port, SavedPageState state) throws IOException {
        var stream = file.startWrite();
        try {
            var output = new DataOutputStream(stream);
            output.writeInt(port);
            output.writeInt(mCodec.getFormat(state));
            output.writeInt(state.version());
            ByteBuffer buffer = state.buffer();
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            output.writeInt(bytes.length);
            output.write(bytes);
            output.flush();
            file.finishWrite(stream);
        } catch (IOException | RuntimeException failure) {
            file.failWrite(stream);
            throw failure;
        }
    }

    private SavedPageState readState(DataInputStream input) throws IOException {
        int format = input.readInt();
        int version = input.readInt();
        int size = input.readInt();
        require(size > 0 && size <= MAX_BYTES, "Invalid WebView snapshot length");
        byte[] bytes = new byte[size];
        input.readFully(bytes);
        require(input.read() == -1, "Unexpected data after WebView state");
        var saved = mCodec.decode(ByteBuffer.wrap(bytes), format, version);
        require(saved != null, "WebView snapshot could not be decoded after process restart");
        return saved;
    }

    private <T> T main(Supplier<T> action) throws Exception {
        var result = new CompletableFuture<T>();
        mInstrumentation.runOnMainSync(
                () -> {
                    try {
                        result.complete(action.get());
                    } catch (RuntimeException | AssertionError error) {
                        result.completeExceptionally(error);
                    }
                });
        return result.get();
    }

    private void main(Runnable action) throws Exception {
        main(
                () -> {
                    action.run();
                    return null;
                });
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private void await(Supplier<Boolean> condition, String message) throws Exception {
        long end = SystemClock.elapsedRealtime() + 15_000;
        do {
            if (main(condition)) return;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < end);
        throw new AssertionError(message);
    }

    private static final class FixtureServer implements AutoCloseable {
        static final String DOWNLOAD_BODY = "browser download fixture";
        private final ServerSocket mSocket;
        private final String mScheme;
        private final Thread mThread;
        final AtomicBoolean receivedFormPost = new AtomicBoolean();
        final AtomicReference<String> receivedFormContentType = new AtomicReference<>();
        final AtomicBoolean receivedRejectedRequest = new AtomicBoolean();
        final AtomicReference<String> receivedFileUpload = new AtomicReference<>("");
        final AtomicBoolean receivedAttachmentGet = new AtomicBoolean();
        final AtomicBoolean receivedAttachmentPost = new AtomicBoolean();
        final AtomicBoolean receivedAutomaticPopup = new AtomicBoolean();
        final AtomicReference<String> opaqueAppCookies = new AtomicReference<>();
        final AtomicReference<String> opaqueAppReferrer = new AtomicReference<>();
        final AtomicInteger autoDarkRequests = new AtomicInteger();
        final AtomicInteger profileCacheRequests = new AtomicInteger();
        final List<DesktopSiteRequest> desktopSiteRequests = new CopyOnWriteArrayList<>();
        final CountDownLatch releaseSlowPage = new CountDownLatch(1);

        FixtureServer(int port) throws IOException {
            this(new ServerSocket(), "http", port);
        }

        FixtureServer(ServerSocket socket, String scheme, int port) throws IOException {
            mSocket = socket;
            mScheme = scheme;
            mSocket.setReuseAddress(true);
            mSocket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port));
            mThread = new Thread(this::serve, "vium-http-fixture");
            mThread.start();
        }

        int port() {
            return mSocket.getLocalPort();
        }

        String url(String path) {
            return mScheme + "://127.0.0.1:" + port() + "/" + path;
        }

        private void serve() {
            while (!mSocket.isClosed()) {
                try (var connection = mSocket.accept()) {
                    connection.setSoTimeout(1500);
                    var input =
                            new BufferedReader(
                                    new InputStreamReader(
                                            connection.getInputStream(),
                                            StandardCharsets.US_ASCII));
                    String request = input.readLine();
                    if (request == null) continue;
                    int size = 0;
                    String contentType = null;
                    String host = "";
                    String userAgent = "";
                    String uaMobile = null;
                    String uaPlatform = null;
                    String cookies = null;
                    String referrer = null;
                    for (String line = input.readLine();
                            line != null && !line.isEmpty();
                            line = input.readLine()) {
                        if (line.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                            size = Integer.parseInt(line.substring(15).trim());
                        } else if (line.regionMatches(true, 0, "Content-Type:", 0, 13)) {
                            contentType = line.substring(13).trim();
                        } else if (line.regionMatches(true, 0, "User-Agent:", 0, 11)) {
                            userAgent = line.substring(11).trim();
                        } else if (line.regionMatches(true, 0, "Host:", 0, 5)) {
                            host = line.substring(5).trim();
                        } else if (line.regionMatches(true, 0, "Sec-CH-UA-Mobile:", 0, 17)) {
                            uaMobile = line.substring(17).trim();
                        } else if (line.regionMatches(true, 0, "Sec-CH-UA-Platform:", 0, 19)) {
                            uaPlatform = line.substring(19).trim();
                        } else if (line.regionMatches(true, 0, "Cookie:", 0, 7)) {
                            cookies = line.substring(7).trim();
                        } else if (line.regionMatches(true, 0, "Referer:", 0, 8)) {
                            referrer = line.substring(8).trim();
                        }
                    }
                    if (size > 0 && size < 1024) {
                        char[] body = new char[size];
                        int consumed = 0;
                        while (consumed < size) {
                            int read = input.read(body, consumed, body.length - consumed);
                            if (read < 0) break;
                            consumed += read;
                        }
                        if (request.startsWith("POST /form ")
                                && "field=value".equals(new String(body))) {
                            receivedFormContentType.set(contentType);
                            receivedFormPost.set(true);
                        }
                        if (request.startsWith("POST /submitted ")) {
                            receivedFileUpload.set(new String(body, 0, consumed));
                        }
                        if (request.startsWith("POST /postattachment ")
                                && "field=value".equals(new String(body, 0, consumed))) {
                            receivedAttachmentPost.set(true);
                        }
                    }
                    String target = request.split(" ")[1];
                    if (target.equals("/ua")) {
                        desktopSiteRequests.add(
                                new DesktopSiteRequest(host, userAgent, uaMobile, uaPlatform));
                    }
                    if (target.equals("/autodark")) autoDarkRequests.incrementAndGet();
                    if (target.equals("/opaqueapp")) {
                        opaqueAppCookies.set(cookies);
                        opaqueAppReferrer.set(referrer);
                    }
                    if (target.equals("/autopopup")) receivedAutomaticPopup.set(true);
                    if (target.equals("/rejected")) receivedRejectedRequest.set(true);
                    if (target.equals("/disconnect")) continue;
                    var output = connection.getOutputStream();
                    if (target.equals("/service-worker/worker.js")) {
                        byte[] worker = """
                                self.addEventListener('install', event => event.waitUntil(self.skipWaiting()));
                                self.addEventListener('activate', event => event.waitUntil(self.clients.claim()));
                                self.addEventListener('fetch', event => {
                                  if (new URL(event.request.url).pathname === '/service-worker/response') {
                                    event.respondWith(new Response('served by worker'));
                                  }
                                });
                                self.addEventListener('sync', event => {
                                  if (event.tag !== 'vium-fixture') return;
                                  event.waitUntil(self.clients.matchAll().then(clients => {
                                    for (const client of clients) client.postMessage('sync delivered');
                                  }));
                                });
                                """.getBytes(StandardCharsets.UTF_8);
                        output.write(("HTTP/1.1 200 OK\r\nContent-Type: application/javascript\r\n"
                                        + "Content-Length: " + worker.length
                                        + "\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.US_ASCII));
                        output.write(worker);
                        output.flush();
                        continue;
                    }
                    if (target.equals("/profilecache")) {
                        String value = Integer.toString(profileCacheRequests.incrementAndGet());
                        output.write(
                                ("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n"
                                                + "Cache-Control: max-age=600\r\nContent-Length: "
                                                + value.length()
                                                + "\r\nConnection: close\r\n\r\n"
                                                + value)
                                        .getBytes(StandardCharsets.US_ASCII));
                        output.flush();
                        continue;
                    }
                    if (target.equals("/attachment") || target.equals("/postattachment")) {
                        if (request.startsWith("GET /attachment ")) receivedAttachmentGet.set(true);
                        output.write(
                                ("HTTP/1.1 200 OK\r\n"
                                     + "Content-Type: text/plain\r\n"
                                     + "Content-Disposition: attachment; filename=fixture.txt\r\n"
                                     + "Content-Length: "
                                                + DOWNLOAD_BODY.length()
                                                + "\r\nConnection: close\r\n\r\n"
                                                + DOWNLOAD_BODY)
                                        .getBytes(StandardCharsets.US_ASCII));
                        output.flush();
                        continue;
                    }
                    if (target.equals("/nobody")) {
                        output.write(
                                "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n"
                                        .getBytes(StandardCharsets.US_ASCII));
                        output.flush();
                        continue;
                    }
                    String destination = switch (target) {
                        case "/redirect" -> "/first";
                        case "/redirectattachment" -> "/attachment";
                        case "/externalredirect" -> "vium-navigation-test://redirect";
                        case "/browserexternalredirect" -> "vium-navigation-test://browser-redirect";
                        default -> null;
                    };
                    if (destination != null) {
                        output.write(
                                ("HTTP/1.1 302 Found\r\nLocation: "
                                                + destination
                                                + "\r\nContent-Length: 0\r\n"
                                                + "Connection: close\r\n\r\n")
                                        .getBytes(StandardCharsets.US_ASCII));
                        output.flush();
                        continue;
                    }
                    String title = target.matches("/[a-z]+") ? target.substring(1) : "fixture";
                    String body = "<!doctype html><title>" + title + "</title><p>" + title + "</p>";
                    if (target.equals("/service-worker/index")) {
                        body = """
                                <!doctype html><title>service-worker/index</title>
                                <script>
                                window.workerProbe = {complete: false, syncEvent: false};
                                async function checkRegistration(manager, ...options) {
                                  if (!manager) return 'API absent';
                                  try {
                                    await manager.register('vium-fixture', ...options);
                                    return 'registered';
                                  } catch (error) {
                                    return error.name;
                                  }
                                }
                                (async () => {
                                  navigator.serviceWorker.addEventListener('message', event => {
                                    if (event.data === 'sync delivered') workerProbe.syncEvent = true;
                                  });
                                  const controlled = navigator.serviceWorker.controller ? Promise.resolve() :
                                      new Promise(resolve => navigator.serviceWorker.addEventListener(
                                          'controllerchange', resolve, {once: true}));
                                  await navigator.serviceWorker.register('worker.js');
                                  const registration = await navigator.serviceWorker.ready;
                                  await controlled;
                                  workerProbe.fetch = await (await fetch('response')).text();
                                  [workerProbe.sync, workerProbe.periodic] = await Promise.all([
                                    checkRegistration(registration.sync),
                                    checkRegistration(registration.periodicSync, {minInterval: 3600000})
                                  ]);
                                })().catch(error => workerProbe.error = error.message)
                                    .finally(() => workerProbe.complete = true);
                                </script>
                                """;
                    }
                    if (target.equals("/fullscreen")) {
                        body = """
                                <!doctype html><meta name='viewport' content='width=device-width, initial-scale=1'>
                                <title>fullscreen</title>
                                <style>button{position:fixed;inset:0;width:100%;height:100%}</style>
                                <button>Enter fullscreen</button>
                                <script>
                                window.fullscreenResult = 'no click';
                                document.querySelector('button').onclick = () => {
                                  window.fullscreenResult = 'clicked';
                                  document.documentElement.requestFullscreen().then(
                                      () => window.fullscreenResult = 'entered',
                                      error => window.fullscreenResult = error.message);
                                };
                                </script>
                                """;
                    } else if (target.equals("/externalnavigation")) {
                        body = """
                                <!doctype html><meta name='viewport' content='width=device-width, initial-scale=1'>
                                <title>externalnavigation</title>
                                <style>body{margin:0;padding-top:88px}a{display:block;height:60px}</style>
                                <a href='/externalredirect'>Redirected app link</a>
                                <a href='vium-navigation-test://direct'>Direct app link</a>
                                <a href='tel:+15550123'>Telephone link</a>
                                <a href='mailto:fixture@example.test'>Email link</a>
                                <iframe id='subframe' style='display:none'></iframe>
                                """;
                    } else if (target.equals("/zoom")) {
                        body =
                                """
                                <!doctype html><html style='zoom:1.25'><title>zoom</title>
                                <meta name='viewport' content='width=device-width, initial-scale=1'>
                                <body style='margin:0'><div style='width:100px;height:30px;
                                background:red'></div></body></html>
                                """;
                    } else if (target.equals("/autodark")) {
                        body =
                                """
                                <!doctype html><title>autodark</title>
                                <style>html,body {margin:0;background:#fafafa;color:#171717}</style>
                                <p>Light only</p>
                                """;
                    } else if (target.equals("/authoreddark")) {
                        body =
                                """
<!doctype html><title>authoreddark</title><meta name='color-scheme' content='light dark'>
<style>
html,body {margin:0;background:#fff;color:#111}
@media (prefers-color-scheme: dark) {
  html,body {background:#142d58;color:#eee}
}
</style>
<p>Author theme</p>
""";
                    } else if (target.equals("/theme")) {
                        body =
                                """
<!doctype html><title>theme</title>
<meta name="theme-color" content="invalid-color">
<meta name="theme-color" media="(prefers-color-scheme: dark)" content="#a52a2a">
<meta id="site-theme" name="THEME-COLOR" content="#3a2b7c">
<meta name="theme-color" content="#1199ff">
<p>Theme color</p>
""";
                    } else if (target.equals("/themenone")) {
                        body =
                                """
                                <!doctype html><title>themenone</title>
                                <iframe src="/theme" title="Embedded theme color"></iframe>
                                """;
                    } else if (target.equals("/dialog")) {
                        body =
                                """
<!doctype html><meta name='viewport' content='width=device-width, initial-scale=1'>
<title>dialog</title>
<style>body{margin:0;padding-top:88px}button{display:block;height:60px;width:100%}</style>
<button onclick="window.addEventListener('beforeunload', event => {
  event.preventDefault(); event.returnValue='discard'; });
  document.title='edited';">Edit</button>
""";
                    } else if (target.equals("/find")) {
                        body =
                                """
<!doctype html><meta name='viewport' content='width=device-width, initial-scale=1'>
<title>find</title>
<p>browser-find-token</p>
<p style='margin-top:200vh'>BROWSER-FIND-TOKEN</p>
<p style='display:none'>browser-find-token</p>
<iframe src='/findframe' title='Embedded search text'></iframe>
""";
                    } else if (target.equals("/findframe")) {
                        body = "<!doctype html><p>browser-find-token</p>";
                    } else if (target.equals("/opener")) {
                        body =
                                """
<!doctype html><meta name='viewport' content='width=device-width, initial-scale=1'>
<title>opener</title>
<style>body{margin:0;padding-top:88px}a,button{display:block;box-sizing:border-box;height:60px;width:100%;line-height:60px}</style>
<a href='/popupchild' target='_blank' rel='noopener'>New tab</a>
<button onclick="window.open('/popupchild', '_blank', 'popup')">Open a window</button>
<script>
document.cookie = 'popup_scope=opener; path=/';
window.addEventListener('message', event => {
    if (event.origin === location.origin && event.data === 'popup-ready') {
        document.title = 'opener-linked';
    }
});
window.open('/autopopup', '_blank');
</script>
""";
                    } else if (target.equals("/popupchild")) {
                        body =
                                """
<!doctype html><title>popupchild</title>
<script>
const linked = window.opener !== null;
const cookie = document.cookie.includes('popup_scope=opener');
document.title = 'popupchild:' + (linked ? 'linked' : 'none') + ':' + (cookie ? 'cookie' : 'empty');
if (linked) window.opener.postMessage('popup-ready', location.origin);
</script>
""";
                    }
                    if (target.equals("/snapshot")) {
                        body =
                                """
<!doctype html><meta name='viewport' content='width=device-width, initial-scale=1'>
<title>snapshot</title><style>body{margin:0}div{height:2000px}</style>
<div style='background:#cc2233'></div>
<div style='background:#2244dd'></div>
""";
                    }
                    if (target.equals("/upload")) {
                        body =
                                """
<!doctype html><meta name='viewport' content='width=device-width, initial-scale=1'>
<title>upload</title>
<style>body{margin:0;padding-top:88px}label{display:block;height:60px;width:100%;line-height:60px}</style>
<label for='one'>Single file</label><input id='one' type='file' accept='text/plain' hidden>
<label for='two'>Multiple files</label><input id='two' type='file' accept='text/plain,application/pdf' multiple hidden>
<label for='camera'>Camera</label><input id='camera' type='file' accept='image/*' capture='environment' hidden>
<script>
for (const input of document.querySelectorAll('input')) {
  input.addEventListener('change', async () => {
    const files = await Promise.all(Array.from(input.files, async f => f.name + '=' + await f.text()));
    const data = new FormData();
    for (const file of input.files) data.append('file', file);
    const response = await fetch('/submitted', {method:'POST', body:data});
    if (!response.ok) throw new Error('Upload failed');
    document.title = input.id + ':' + files.join('|');
  });
}
</script>
""";
                    }
                    if (target.equals("/withiframe")) body += "<iframe src='/disconnect'></iframe>";
                    if (target.equals("/trusted") && mScheme.equals("https")) {
                        body += "<iframe src='https://localhost:" + port() + "/rejected'></iframe>";
                    }
                    boolean slow = target.equals("/slow");
                    if (slow) {
                        char[] padding = new char[16_384];
                        Arrays.fill(padding, 'x');
                        body += "<p>" + new String(padding) + "</p>";
                    }
                    byte[] page = body.getBytes(StandardCharsets.UTF_8);
                    output.write(
                            ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=UTF-8\r\n"
                                            + "Content-Length: "
                                            + (page.length + (slow ? 1 : 0))
                                            + "\r\nConnection: close\r\n\r\n")
                                    .getBytes(StandardCharsets.US_ASCII));
                    output.write(page);
                    output.flush();
                    if (slow && releaseSlowPage.await(20, TimeUnit.SECONDS)) output.write(' ');
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (IOException | IllegalArgumentException error) {
                    if (mSocket.isClosed()) return;
                }
            }
        }

        @Override
        public void close() throws IOException, InterruptedException {
            mSocket.close();
            mThread.join(2000);
        }
    }
}

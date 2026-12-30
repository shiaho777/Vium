package org.chromium.chrome.browser.engine.webview;

import static org.chromium.chrome.browser.engine.webview.WebViewPageStateCodec.BROWSER_PAGE_ENTRY_PREFIX;

import android.Manifest;
import android.content.Context;
import android.content.MutableContextWrapper;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.text.TextUtils;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.graphics.Rect;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.HttpAuthHandler;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SafeBrowsingResponse;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.Navigation;
import androidx.webkit.NavigationListener;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.DeferredNavigation;
import org.chromium.chrome.browser.engine.NavigationRequest;
import org.chromium.chrome.browser.engine.OfflineArchiveView;
import org.chromium.chrome.browser.engine.OfflineErrorView;
import org.chromium.chrome.browser.engine.PageCredentialDelegate;
import org.chromium.chrome.browser.engine.PageAutofillDelegate;
import org.chromium.chrome.browser.engine.PageDownloadRequest;
import org.chromium.chrome.browser.engine.PageExternalNavigation;
import org.chromium.chrome.browser.engine.PageHistory;
import org.chromium.chrome.browser.engine.PageHttpAuthRequest;
import org.chromium.chrome.browser.engine.PageJavaScriptDialogRequest.Type;
import org.chromium.chrome.browser.engine.PageLinkContextMenu;
import org.chromium.chrome.browser.engine.PageLoadObserver;
import org.chromium.chrome.browser.engine.PagePermissionRequest;
import org.chromium.chrome.browser.engine.PagePermissionSettings;
import org.chromium.chrome.browser.engine.PageSession;
import org.chromium.chrome.browser.engine.PageSessionFactory;
import org.chromium.chrome.browser.engine.PageUnloadRequest;
import org.chromium.chrome.browser.engine.PageWindowRequest;
import org.chromium.chrome.browser.engine.PreparedPage;
import org.chromium.chrome.browser.engine.PrimaryPageNavigation;
import org.chromium.chrome.browser.engine.SavedPageState;
import org.chromium.chrome.browser.engine.webview.WebViewPageStateCodec.BrowserPageEntry;
import org.chromium.chrome.browser.engine.webview.WebViewPageStateCodec.PageState;
import org.chromium.components.find_in_page.FindSession;
import org.chromium.components.security_state.ConnectionMaliciousContentStatus;
import org.chromium.components.security_state.ConnectionSecurityLevel;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;

@NullMarked
public final class WebViewPageSession implements PageSession {
    private static final String OPAQUE_DOCUMENT_PREFIX = "data:text/html;vium-navigation=";
    private final @Nullable String mProfileName;
    private Consumer<@Nullable View> mSurfaceChanged;
    private PageLoadObserver mLoadObserver;
    private boolean mAttachingPreview;
    private @Nullable FullscreenPage mFullscreenPage;
    private boolean mFullscreenExitRequested;
    private final WebViewFileChooser mFileChooser;
    private final WebViewJavaScriptDialogs mJavaScriptDialogs;
    private final WebViewSitePermissions mSitePermissions;
    private final WebViewPermissionRequests mPermissionRequests;
    private final WebViewCredentialInteraction mCredentialInteraction;
    private final WebViewAutofillInteraction mAutofillInteraction;
    private @Nullable PageAutofillDelegate mAutofillDelegate;
    private @Nullable PageCredentialDelegate mCredentialDelegate;
    private final Runnable mSoundSettingsChanged = this::refreshPageAudio;
    private @Nullable String mSoundCommittedUrl;
    private boolean mBrowserPageAudioMuted;
    private BooleanSupplier mProtectedMediaIdentifierPolicy = () -> true;
    private final WebViewThemeColor mPageThemeColor;
    private final WebViewProfileSessions.@Nullable PrivateProfile mPrivateProfile;
    private final WebViewPageSecurity mPageSecurity = new WebViewPageSecurity();
    private final Handler mUiHandler = new Handler(Looper.getMainLooper());
    private final Set<WebView> mPreparedViews = new HashSet<>();
    private boolean mPaymentInstrumentQueriesEnabled = true;
    private boolean mSafeBrowsingEnabled = true;
    private Predicate<String> mThirdPartyCookiePolicy = url -> false;
    private final Map<String, BrowserPageEntry> mBrowserPages = new LinkedHashMap<>();
    private Predicate<String> mBrowserPageResolver = url -> false;
    private Predicate<String> mIsNewTabPage = url -> false;
    private @Nullable Predicate<String> mDesktopSitePolicy;
    private Predicate<String> mAutoDarkeningPolicy = url -> false;
    private Predicate<String> mJavaScriptPolicy = url -> true;
    private Predicate<String> mPopupPolicy = url -> false;
    private @Nullable ToDoubleFunction<String> mPageZoomPolicy;
    private Predicate<PageExternalNavigation> mExternalNavigationInterceptor = request -> false;
    private long mExternalNavigationChainId;
    private @Nullable Integer mBrowserNavigationTransition;
    private @Nullable Object mDeferredUserAgentNavigation;
    private boolean mUseDesktopSite;
    private Context mWindowContext;
    private boolean mHasAssignedHost;
    private @Nullable WebView mView;
    private @Nullable WebViewTabInteractions mTabInteractions;
    private @Nullable WebViewOfflineError mOfflineError;
    private @Nullable String mOfflineFailureUrl;
    private long mOfflineFailureId;
    private @Nullable OfflineArchivePresentation mOfflineArchive;
    private @Nullable ReaderPagePresentation mReaderPage;
    private @Nullable String mExpectedGetNavigation;
    private @Nullable String mRecentSnapshotUrl;
    private long mCaptureVersion;
    private @Nullable PendingHttpAuth mHttpAuth;
    private @Nullable PagePrint mPagePrint;
    private @Nullable WebViewFindSession mFindSession;
    private PageVisibility mVisibility = PageVisibility.VISIBLE;
    private long mVisibilityChangedAtMillis = SystemClock.elapsedRealtime();
    private @Nullable String mPendingUrl;
    private @Nullable NavigationRequest mOpaqueNavigation;
    private @Nullable String mLoadingUrl;
    private @Nullable String mStoppedLoadUrl;
    private @Nullable PrimaryPageNavigation mLegacyNavigation;
    private @Nullable String mLegacyFailedUrl;
    private @Nullable HistoryTraversal mHistoryTraversal;
    private boolean mLegacyHasCommitted;
    private boolean mThemeDocumentError;
    private @Nullable Integer mCacheModeBeforeReload;
    private boolean mReloading;
    private @Nullable PageState mDiscardedState;
    private @Nullable PageHistory mDiscardedHistory;
    private @Nullable PortableHistory mImportedHistory;
    private @Nullable String mRestoredBrowserPageMarker;
    private boolean mNeedsReload;
    private boolean mClosed;

    private record FullscreenPage(
            SessionChromeClient client, View view, WebChromeClient.CustomViewCallback callback) {}
    private boolean mNetworkBlocked;
    private boolean mOpenedByPage;
    private @ConnectionSecurityLevel int mLastNotifiedSecurityLevel = ConnectionSecurityLevel.NONE;
    private @ConnectionMaliciousContentStatus int mLastNotifiedThreat =
            ConnectionMaliciousContentStatus.NONE;

    private record HistoryTraversal(String url, int offset) {}

    private final class PendingHttpAuth {
        private final HttpAuthHandler mHandler;
        private final PageHttpAuthRequest mRequest;

        PendingHttpAuth(HttpAuthHandler handler, String host, boolean insecure) {
            mHandler = handler;
            mRequest = new PageHttpAuthRequest(host, insecure, this::proceed, this::cancel);
        }

        private void proceed(String username, String password) {
            finish(() -> mHandler.proceed(username, password));
        }

        private void cancel() {
            finish(mHandler::cancel);
        }

        private void finish(Runnable sendResult) {
            if (mHttpAuth != this) return;
            mHttpAuth = null;
            try {
                sendResult.run();
            } finally {
                mLoadObserver.onPageHttpAuthFinished(mRequest);
            }
        }
    }

    private final class PagePrint extends PrintDocumentAdapter {
        private final PrintDocumentAdapter mAdapter;
        private boolean mStarted;
        private boolean mFinished;

        PagePrint(WebView view, String documentName) {
            mAdapter = view.createPrintDocumentAdapter(documentName);
        }

        @Override
        public void onStart() {
            if (mFinished || mStarted) return;
            mStarted = true;
            applySurfaceVisibility();
            mAdapter.onStart();
        }

        @Override
        public void onLayout(
                PrintAttributes oldAttributes,
                PrintAttributes newAttributes,
                CancellationSignal cancellation,
                LayoutResultCallback callback,
                Bundle extras) {
            if (mFinished || cancellation.isCanceled()) {
                callback.onLayoutCancelled();
                return;
            }
            mAdapter.onLayout(oldAttributes, newAttributes, cancellation, callback, extras);
        }

        @Override
        public void onWrite(
                PageRange[] pages,
                ParcelFileDescriptor destination,
                CancellationSignal cancellation,
                WriteResultCallback callback) {
            if (mFinished || cancellation.isCanceled()) {
                try {
                    destination.close();
                } catch (IOException failure) {
                    callback.onWriteFailed(null);
                    return;
                }
                callback.onWriteCancelled();
                return;
            }
            mAdapter.onWrite(pages, destination, cancellation, callback);
        }

        @Override
        public void onFinish() {
            if (mFinished) return;
            mFinished = true;
            try {
                if (mStarted) mAdapter.onFinish();
            } finally {
                if (mPagePrint == this) {
                    mPagePrint = null;
                    applySurfaceVisibility();
                }
            }
        }
    }

    public WebViewPageSession(
            Context windowContext,
            @Nullable String profileName,
            Consumer<@Nullable View> surfaceChanged,
            PageLoadObserver loadObserver) {
        this(
                windowContext,
                profileName,
                surfaceChanged,
                loadObserver,
                WebViewSitePermissions.inMemory(profileName));
    }

    public WebViewPageSession(
            Context windowContext,
            @Nullable String profileName,
            Consumer<@Nullable View> surfaceChanged,
            PageLoadObserver loadObserver,
            WebViewSitePermissions sitePermissions) {
        this(windowContext, profileName, surfaceChanged, loadObserver, sitePermissions, null);
    }

    WebViewPageSession(
            Context windowContext,
            @Nullable String profileName,
            Consumer<@Nullable View> surfaceChanged,
            PageLoadObserver loadObserver,
            WebViewSitePermissions sitePermissions,
            WebViewProfileSessions.@Nullable PrivateProfile privateProfile) {
        if (profileName != null && profileName.trim().isEmpty()) {
            throw new IllegalArgumentException("WebView profile name must be nonempty");
        }
        if (!Objects.equals(profileName, sitePermissions.getProfileName())) {
            throw new IllegalArgumentException("Permission storage belongs to another profile");
        }
        mWindowContext = windowContext;
        mProfileName = profileName;
        mSurfaceChanged = surfaceChanged;
        mLoadObserver = loadObserver;
        Supplier<PageLoadObserver> observer = () -> mLoadObserver;
        mPageThemeColor = new WebViewThemeColor(observer);
        mFileChooser = new WebViewFileChooser(observer);
        mJavaScriptDialogs = new WebViewJavaScriptDialogs(observer);
        mSitePermissions = sitePermissions;
        mPrivateProfile = privateProfile;
        mPermissionRequests =
                new WebViewPermissionRequests(
                        mSitePermissions, observer, this::getPermissionRequestOrigin);
        mCredentialInteraction = new WebViewCredentialInteraction(() -> mCredentialDelegate,
                this::canUseCredentials, this::getLastCommittedPageUrl);
        mAutofillInteraction = new WebViewAutofillInteraction(() -> mAutofillDelegate,
                this::canUseCredentials, this::getLastCommittedPageUrl);
        WebViewProfileSessions.registerPageSession(this, privateProfile != null);
        mSitePermissions.addSoundObserver(mSoundSettingsChanged);
    }

    void setNetworkBlocked(boolean blocked) {
        if (mClosed || mNetworkBlocked == blocked) return;
        mNetworkBlocked = blocked;
        if (blocked) cancelHttpAuth();
        if (mView != null) applyNetworkRestriction(mView);
        for (var view : new ArrayList<>(mPreparedViews)) {
            if (view != mView && mPreparedViews.contains(view)) applyNetworkRestriction(view);
        }
    }

    private void applyNetworkRestriction(WebView view) {
        view.getSettings().setBlockNetworkLoads(mNetworkBlocked);
        if (mNetworkBlocked) view.stopLoading();
    }

    private static final class WebViewDeferredNavigation implements DeferredNavigation {
        final NavigationRequest request;
        boolean discarded;

        WebViewDeferredNavigation(NavigationRequest request) {
            this.request = request;
        }

        @Override
        public String url() {
            return request.url;
        }

        @Override
        public void discard() {
            discarded = true;
        }
    }

    @Override
    public DeferredNavigation deferNavigation(NavigationRequest request) {
        return new WebViewDeferredNavigation(request);
    }

    @Override
    public boolean loadRestoreFallback(String url) {
        var request = urlRequest(url);
        if (!canNavigate(request)) return false;
        navigate(request);
        return true;
    }

    @Override
    public boolean canNavigate(NavigationRequest request) {
        if (request.url.startsWith(BROWSER_PAGE_ENTRY_PREFIX) || isOpaqueDocument(request.url)) {
            return false;
        }
        if (mBrowserPageResolver.test(request.url)) return isBrowserPageRequest(request);
        try {
            validate(request);
        } catch (IllegalArgumentException | UnsupportedOperationException unsupported) {
            return false;
        }
        return true;
    }

    @Override
    public void setExternalNavigationInterceptor(Predicate<PageExternalNavigation> interceptor) {
        mExternalNavigationInterceptor = interceptor;
    }

    @Override
    public @Nullable InteractionTracker startInteractionTracking() {
        if (mClosed) return null;
        var interactions = mTabInteractions;
        if (interactions != null) return interactions;
        interactions = new WebViewTabInteractions();
        mTabInteractions = interactions;
        if (mView != null) attachTabInteractions(mView);
        for (var view : mPreparedViews) attachTabInteractions(view);
        return interactions;
    }

    @Override
    public @Nullable VerticalScrollPosition getVerticalScrollPosition() {
        if (mOfflineError != null || (mOfflineArchive != null && mOfflineArchive.mShown)) return null;
        return mView instanceof SessionView view ? view.getVerticalScrollPosition() : null;
    }

    private void attachTabInteractions(WebView view) {
        var interactions = mTabInteractions;
        if (interactions != null) {
            interactions.attach(view, () -> view == mView && mVisibility == PageVisibility.VISIBLE);
        }
    }

    @Override
    public void setBrowserPageResolver(Predicate<String> resolver, Predicate<String> isNewTabPage) {
        mBrowserPageResolver = resolver;
        mIsNewTabPage = isNewTabPage;
    }

    @Override
    public void setDesktopSitePolicy(Predicate<String> policy) {
        mDesktopSitePolicy = policy;
    }

    @Override
    public void setAutoDarkeningPolicy(Predicate<String> policy) {
        mAutoDarkeningPolicy = policy;
        refreshRenderingPreferences();
    }

    @Override
    public void setPageContentPolicy(Predicate<String> javaScriptAllowed,
            Predicate<String> automaticPopupsAllowed) {
        mJavaScriptPolicy = javaScriptAllowed;
        mPopupPolicy = automaticPopupsAllowed;
        refreshRenderingPreferences();
    }

    @Override
    public void setCredentialDelegate(@Nullable PageCredentialDelegate delegate) {
        if (mPrivateProfile != null) return;
        boolean attach = mCredentialDelegate == null && delegate != null;
        mCredentialDelegate = delegate;
        if (delegate == null) mCredentialInteraction.invalidate();
        if (attach) {
            if (mView != null) mCredentialInteraction.attach(mView);
            for (var view : mPreparedViews) mCredentialInteraction.attach(view);
        }
    }

    @Override
    public void setAutofillDelegate(@Nullable PageAutofillDelegate delegate) {
        if (mPrivateProfile != null) return;
        if (mAutofillDelegate != null && mAutofillDelegate != delegate) mAutofillInteraction.invalidate();
        mAutofillDelegate = delegate;
        if (delegate != null) {
            if (mView != null) mAutofillInteraction.attach(mView);
            for (var view : mPreparedViews) mAutofillInteraction.attach(view);
        }
    }

    private boolean canUseCredentials(WebView view) {
        return view == mView && mPrivateProfile == null && !mClosed && !mNetworkBlocked
                && mVisibility == PageVisibility.VISIBLE && view.isShown() && view.hasWindowFocus()
                && mReaderPage == null && mOfflineArchive == null && mOfflineError == null
                && getSecurityLevel() == ConnectionSecurityLevel.SECURE;
    }

    @Override
    public boolean supportsPageZoom() {
        return true;
    }

    @Override
    public @Nullable String getPageZoomHost() {
        return WebViewPageZoom.getHost(getCurrentHistoryUrl());
    }

    @Override
    public void setPageZoomPolicy(ToDoubleFunction<String> scaleForHost) {
        mPageZoomPolicy = scaleForHost;
        refreshPageZoom();
    }

    @Override
    public void refreshPageZoom() {
        WebView view = mView;
        if (view != null) applyPageZoom(view, getCurrentHistoryUrl());
    }

    private void applyPageZoom(WebView view, @Nullable String url) {
        var policy = mPageZoomPolicy;
        if (policy == null) return;
        String host = WebViewPageZoom.getHost(url);
        if (host != null) WebViewPageZoom.apply(view, host, policy.applyAsDouble(host));
    }

    @Override
    public void setBrowserPageTitle(String url, String title) {
        String marker = getCurrentBrowserPageMarker();
        if (marker == null) return;
        BrowserPageEntry page = mBrowserPages.get(marker);
        if (page != null && page.url().equals(url)) {
            mBrowserPages.put(marker, new BrowserPageEntry(url, title, page.values()));
        }
    }

    @Override
    public @Nullable String getBrowserPageValue(String key) {
        String marker = getCurrentBrowserPageMarker();
        BrowserPageEntry page = marker == null ? null : mBrowserPages.get(marker);
        return page == null ? null : page.values().get(key);
    }

    @Override
    public void setBrowserPageValue(String key, String value) {
        String marker = getCurrentBrowserPageMarker();
        if (marker == null) return;
        BrowserPageEntry page = mBrowserPages.get(marker);
        if (page == null) return;
        var values = new LinkedHashMap<>(page.values());
        values.put(key, value);
        mBrowserPages.put(marker, new BrowserPageEntry(page.url(), page.title(), values));
    }

    private @Nullable String getCurrentBrowserPageMarker() {
        if (mBrowserPages.isEmpty()) return null;
        String url = getCurrentHistoryUrl();
        return url != null && browserPageUrl(url) != null ? url : null;
    }

    @Override
    public boolean hasCommittedCertificateError() {
        return mPageSecurity.hasCommittedCertificateError();
    }

    @Override
    public @Nullable String getLastCommittedPageUrl() {
        var offline = getActiveOfflineDocument();
        if (offline != null) return offline.url();
        String url = getCurrentHistoryUrl();
        return url == null || isOpaqueDocument(url) ? null : visibleUrl(url);
    }

    private @Nullable String getCurrentHistoryUrl() {
        WebView view = mView;
        if (view == null) return null;
        var current = view.copyBackForwardList().getCurrentItem();
        return current == null ? null : current.getUrl();
    }

    private static boolean isBrowserPageRequest(NavigationRequest request) {
        return !request.hasOpaqueInitiator
                && !request.hasPostData()
                && (request.verbatimHeaders == null || request.verbatimHeaders.trim().isEmpty());
    }

    private final class WebViewPreparedPage implements PreparedPage {
        private final WebView mPreparedView;
        private final boolean mInitiallyHidden;
        private final @Nullable NavigationRequest mPending;
        private final Map<String, BrowserPageEntry> mRestoredBrowserPages;

        WebViewPreparedPage(
                WebView view,
                boolean initiallyHidden,
                @Nullable NavigationRequest pending,
                Map<String, BrowserPageEntry> restoredBrowserPages) {
            mPreparedView = view;
            mInitiallyHidden = initiallyHidden;
            mPending = pending;
            mRestoredBrowserPages = restoredBrowserPages;
        }

        @Override
        public void setViewportSize(int width, int height) {
            if (width <= 0 || height <= 0 || !mPreparedViews.contains(mPreparedView)) return;
            mPreparedView.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            mPreparedView.layout(0, 0, width, height);
        }

        @Override
        public void attach() {
            if (!mPreparedViews.remove(mPreparedView)) {
                throw new IllegalStateException("Prepared page is no longer available");
            }

            WebView previous = mView;
            resetPagePresentation(false);
            resetCaptureNavigation();
            mJavaScriptDialogs.cancel();
            forgetFindSession();
            boolean wasLoading = mLoadingUrl != null;
            if (previous != null && mTabInteractions != null) mTabInteractions.reset();
            mView = mPreparedView;
            mImportedHistory = ((SessionView) mPreparedView).mImported;
            mUseDesktopSite = desktopSite(mPreparedView).isEnabled();
            mBrowserPages.clear();
            mBrowserPages.putAll(mRestoredBrowserPages);
            mRestoredBrowserPageMarker = null;
            mDiscardedState = null;
            mDiscardedHistory = null;
            mNeedsReload = false;
            mPendingUrl = null;
            mLoadingUrl = null;
            mStoppedLoadUrl = null;
            mLegacyNavigation = null;
            mLegacyFailedUrl = null;
            mHistoryTraversal = null;
            mLegacyHasCommitted = mPreparedView.copyBackForwardList().getCurrentIndex() >= 0;
            mThemeDocumentError = false;
            mPageSecurity.reset();
            mFileChooser.cancel();
            mPermissionRequests.cancelAll();
            mCacheModeBeforeReload = null;
            mReloading = false;
            mPageThemeColor.clear();
            mSoundCommittedUrl = getLastCommittedPageUrl();
            refreshPageAudio();
            if (previous != null) destroyView(previous);
            finishReparenting();
            setVisibility(mInitiallyHidden ? PageVisibility.HIDDEN : PageVisibility.VISIBLE);
            mSurfaceChanged.accept(mPreparedView);
            notifySecurityStateChanged();
            if (wasLoading && mLoadingUrl == null) mLoadObserver.onLoadStopped();
            if (mView != mPreparedView) return;
            if (mPending != null) {
                navigate(mPending);
            } else if (!mBrowserPages.isEmpty()) {
                var currentEntry = mPreparedView.copyBackForwardList().getCurrentItem();
                if (currentEntry != null && mBrowserPages.containsKey(currentEntry.getUrl())) {
                    String marker = currentEntry.getUrl();
                    mRestoredBrowserPageMarker = marker;
                    mLoadObserver.onPrimaryNavigationFinished(
                            visibleNavigation(
                                    new PrimaryPageNavigation(
                                            marker, false, true, false, false, false, false)));
                }
            }
        }
    }

    @Override
    public @Nullable PageSessionFactory getPreviewTabFactory(PageLoadObserver preview) {
        var view = mView;
        if (view == null || mClosed || mPrivateProfile != null || mHasAssignedHost
                || mAttachingPreview || mLoadObserver != preview) return null;
        return (Context context, Consumer<@Nullable View> surfaceChanged, PageLoadObserver observer) -> {
            if (Looper.myLooper() != Looper.getMainLooper() || mClosed || mView != view
                    || mHasAssignedHost || mAttachingPreview || mLoadObserver != preview) {
                throw new IllegalStateException("Preview is no longer available");
            }
            mAttachingPreview = true;
            mSurfaceChanged.accept(null);
            mSurfaceChanged = surfaceChanged;
            mLoadObserver = observer;
            mWindowContext = context;
            mExternalNavigationInterceptor = request -> false;
            return this;
        };
    }

    private void attachPreview(WebView view, boolean initiallyHidden) {
        if (!mAttachingPreview || view != mView || mClosed) {
            throw new IllegalStateException("Preview is no longer available");
        }
        mAttachingPreview = false;
        setVisibility(initiallyHidden ? PageVisibility.HIDDEN : PageVisibility.VISIBLE);
        mSurfaceChanged.accept(view);
        var url = getLastCommittedPageUrl();
        if (url != null && isWebUrl(url)) {
            mLoadObserver.onPrimaryNavigationFinished(
                    new PrimaryPageNavigation(url, false, true, mThemeDocumentError, false, false, false));
            var favicon = view.getFavicon();
            if (favicon != null && !mThemeDocumentError) notifyFaviconChanged(url, favicon);
        }
        mLoadObserver.onPageThemeColorChanged(mPageThemeColor.getColor());
        mLoadObserver.onPageSecurityStateChanged();
        var loading = mLoadingUrl;
        if (loading != null) {
            mLoadObserver.onLoadStarted(true);
            mLoadObserver.onPageLoadStarted(visibleUrl(loading));
            mLoadObserver.onPageLoadProgressChanged(getLoadProgress());
        }
    }

    @Override
    public PreparedPage prepareNewPage(boolean initiallyHidden, boolean initializeRenderer) {
        var view = mView;
        if (mAttachingPreview && view != null) {
            return new PreparedPage() {
                @Override
                public void setViewportSize(int width, int height) {}

                @Override
                public void attach() {
                    attachPreview(view, initiallyHidden);
                }
            };
        }
        return new WebViewPreparedPage(createView(), initiallyHidden, null, Collections.emptyMap());
    }

    @Override
    public @Nullable PreparedPage prepareRestoredPage(
            SavedPageState state, boolean initiallyHidden, boolean noRenderer) {
        return prepareRestoredPage(state, initiallyHidden, null);
    }

    @Override
    public @Nullable PreparedPage prepareRestoredPageForNavigation(
            SavedPageState state, boolean initiallyHidden, NavigationRequest request) {
        return prepareRestoredPage(state, initiallyHidden, request);
    }

    private @Nullable PreparedPage prepareRestoredPage(
            SavedPageState state,
            boolean initiallyHidden,
            @Nullable NavigationRequest replacement) {
        if (!(state instanceof PageState pageState)
                || !Objects.equals(pageState.profile, mProfileName)) return null;
        boolean sameProvider = pageState.provider.equals(providerPackageName());
        boolean plugin = EngineRegistry.isPluginPackage(pageState.provider);
        if (!sameProvider && (!plugin || mPrivateProfile != null)) return null;
        Bundle saved = sameProvider ? PortableHistory.nativeBundle(pageState) : new Bundle();
        boolean restoreNative = !saved.isEmpty();
        PortableHistory imported = null;
        if (mPrivateProfile == null && (plugin || !restoreNative
                || PortableHistory.imported(pageState.historyBundle()))) {
            imported = PortableHistory.read(pageState,url ->
                    (isWebUrl(url) || mBrowserPageResolver.test(url)) && canNavigate(urlRequest(url)));
        }
        NavigationRequest pending = replacement == null ? pageState.pending : replacement;
        if (plugin && replacement == null && pending != null
                && (pending.hasPostData() || pending.hasOpaqueInitiator)) return null;
        boolean resumeCurrent = !restoreNative && pending == null && pageState.url != null;
        if (resumeCurrent && pageState.url != null) {
            if (plugin && !isWebUrl(pageState.url) && !mBrowserPageResolver.test(pageState.url)) return null;
            pending = urlRequest(pageState.url);
        }
        if (!restoreNative && pending == null) return null;
        if (pending != null && !canNavigate(pending)) return null;
        SessionView view = createView();
        applyDesktopSiteForUrl(view, pending == null ? pageState.url : pending.url);
        applyAutoDarkening(view, pending == null ? pageState.url : pending.url);
        applyPageContentSettings(view, pending == null ? pageState.url : pending.url);
        Map<String, BrowserPageEntry> browserPages = Collections.emptyMap();
        view.mImported = imported;
        if (resumeCurrent && imported != null && pageState.url != null) {
            int position = imported.index();
            imported.select(position,imported.offset(position));
            view.mReadingUrl = pageState.url;
            view.mReadingOffset = Math.round(imported.offset(position) * view.getResources().getDisplayMetrics().density);
        }
        if (restoreNative) {
            try {
                WebBackForwardList history = view.restoreState(saved);
                if (history == null) {
                    destroyPreparedView(view);
                    return null;
                }
                browserPages = getBrowserPagesInHistory(history, pageState.browserPages);
                if (imported != null) imported.restored(history.getCurrentIndex());
                if (pending == null && pageState.scrollY > 0 && pageState.url != null
                        && isWebUrl(pageState.url) && history.getCurrentItem() != null
                        && pageState.url.equals(history.getCurrentItem().getUrl())) {
                    view.mReadingUrl = pageState.url;
                    view.mReadingOffset = pageState.scrollY;
                }
            } catch (RuntimeException failure) {
                destroyPreparedView(view);
                return null;
            }
        }
        return new WebViewPreparedPage(view, initiallyHidden, pending, browserPages);
    }

    @Override
    public boolean supportsPaymentRequest() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.PAYMENT_REQUEST);
    }

    @Override
    public void setSafeBrowsingEnabled(boolean enabled) {
        if (mSafeBrowsingEnabled == enabled) return;
        mSafeBrowsingEnabled = enabled;
        if (mView != null) applySafeBrowsing(mView);
        for (var prepared : mPreparedViews) applySafeBrowsing(prepared);
    }

    private void applySafeBrowsing(WebView view) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            WebSettingsCompat.setSafeBrowsingEnabled(view.getSettings(), mSafeBrowsingEnabled);
        }
    }

    @Override
    public void setThirdPartyCookiePolicy(Predicate<String> acceptsThirdPartyCookies) {
        mThirdPartyCookiePolicy = acceptsThirdPartyCookies;
        refreshRenderingPreferences();
    }

    @Override
    public void setPaymentInstrumentQueriesEnabled(boolean enabled) {
        if (mPaymentInstrumentQueriesEnabled == enabled) return;
        mPaymentInstrumentQueriesEnabled = enabled;
        if (!supportsPaymentRequest()) return;
        if (mView != null) {
            WebSettingsCompat.setHasEnrolledInstrumentEnabled(mView.getSettings(), enabled);
        }
        for (var prepared : mPreparedViews) {
            WebSettingsCompat.setHasEnrolledInstrumentEnabled(prepared.getSettings(), enabled);
        }
    }

    @SuppressWarnings("SetJavaScriptEnabled")
    private SessionView createView() {
        if (mClosed) throw new IllegalStateException("Page session is closed");
        var view = new SessionView(new MutableContextWrapper(mWindowContext));
        try {
            if (mProfileName != null) {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                    WebViewCompat.setProfile(view, mProfileName);
                    if (mPrivateProfile != null) mPrivateProfile.markStorageUsed();
                } else {
                    throw new UnsupportedOperationException(
                            "This WebView provider does not support profiles");
                }
            }
            applyPageContentSettings(view, null);
            view.getSettings().setDomStorageEnabled(true);
            if (mPrivateProfile != null) {
                view.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            }
            applySafeBrowsing(view);
            configureWebAuthentication(view);
            if (supportsPaymentRequest()) {
                WebSettingsCompat.setHasEnrolledInstrumentEnabled(
                        view.getSettings(), mPaymentInstrumentQueriesEnabled);
                WebSettingsCompat.setPaymentRequestEnabled(view.getSettings(), true);
            }
            view.getSettings().setSupportMultipleWindows(true);
            view.getSettings().setAllowFileAccess(false);
            view.getSettings().setAllowContentAccess(false);
            view.getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            if (mNetworkBlocked) view.getSettings().setBlockNetworkLoads(true);
            view.setForceDarkAllowed(false);
            applyAutoDarkening(view, null);
            desktopSite(view).setEnabled(mUseDesktopSite);
            boolean supportsNavigationListener =
                    WebViewFeature.isFeatureSupported(WebViewFeature.NAVIGATION_LISTENER);
            SessionClient client = new SessionClient(!supportsNavigationListener);
            if (supportsNavigationListener) {
                WebViewCompat.addNavigationListener(view, new SessionNavigationListener(view));
            }
            view.setWebViewClient(client);
            view.setWebChromeClient(new SessionChromeClient(view));
            attachTabInteractions(view);
            if (mPrivateProfile == null && mCredentialDelegate != null) {
                mCredentialInteraction.attach(view);
            }
            if (mPrivateProfile == null && mAutofillDelegate != null) mAutofillInteraction.attach(view);
            view.setOnLongClickListener(target -> view.showLinkContextMenu());
            view.setDownloadListener(
                    (url, userAgent, disposition, mimeType, length) ->
                            onDownloadRequested(
                                    view,
                                    client.downloadRequest(
                                            url, userAgent, disposition, mimeType, length)));
            mPreparedViews.add(view);
            return view;
        } catch (RuntimeException failure) {
            destroyView(view);
            throw failure;
        }
    }

    private void configureWebAuthentication(WebView view) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) return;
        boolean canUseBrowserMode =
                mPrivateProfile == null
                        && view.getContext().checkSelfPermission(
                                        Manifest.permission.CREDENTIAL_MANAGER_SET_ORIGIN)
                                == PackageManager.PERMISSION_GRANTED;
        WebSettingsCompat.setWebAuthenticationSupport(
                view.getSettings(),
                canUseBrowserMode
                        ? WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER
                        : WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_NONE);
    }

    private final class NewWindowSession implements PageSessionFactory {
        private @Nullable WebViewPageSession mChild;
        private boolean mReturned;

        @Override
        public PageSession create(
                Context context,
                Consumer<@Nullable View> surfaceChanged,
                PageLoadObserver observer) {
            if (Looper.myLooper() != Looper.getMainLooper()
                    || mClosed
                    || mReturned
                    || mChild != null) {
                throw new IllegalStateException("The window request can only create one session");
            }
            var child =
                    mPrivateProfile == null
                            ? new WebViewPageSession(
                                    context,
                                    mProfileName,
                                    surfaceChanged,
                                    observer,
                                    mSitePermissions)
                            : mPrivateProfile.create(context, surfaceChanged, observer);
            child.mUseDesktopSite = mUseDesktopSite;
            child.mSafeBrowsingEnabled = mSafeBrowsingEnabled;
            child.mThirdPartyCookiePolicy = mThirdPartyCookiePolicy;
            child.mPaymentInstrumentQueriesEnabled = mPaymentInstrumentQueriesEnabled;
            child.mJavaScriptPolicy = mJavaScriptPolicy;
            child.mPopupPolicy = mPopupPolicy;
            child.setProtectedMediaIdentifierPolicy(mProtectedMediaIdentifierPolicy);
            mChild = child;
            child.mOpenedByPage = true;
            return child;
        }

        boolean open(boolean dialog, Message result, WebView.WebViewTransport transport) {
            boolean handedOff = false;
            var handoffResult = new CompletableFuture<Boolean>();
            try {
                boolean accepted =
                        mLoadObserver.onPageWindowRequested(
                                new PageWindowRequest(dialog, this, handoffResult));
                WebViewPageSession child = mChild;
                if (!accepted || child == null) return false;
                WebView childView = child.mView;
                if (childView == null || childView.getUrl() != null || child.mPendingUrl != null) {
                    return false;
                }
                transport.setWebView(childView);
                result.sendToTarget();
                handedOff = true;
                return true;
            } finally {
                mReturned = true;
                WebViewPageSession child = mChild;
                mChild = null;
                handoffResult.complete(handedOff);
                if (!handedOff && child != null) child.close();
            }
        }
    }

    private int mSelectionLinkMenuId;
    private @Nullable String mSelectionLinkLabel;
    private @Nullable Runnable mSelectionLinkAction;
    private Predicate<String> mSelectionLinkAllowed = url -> false;

    @Override
    public void setSelectionLinkAction(int menuId, String label, Predicate<String> allowed, Runnable action) {
        mSelectionLinkMenuId = menuId;
        mSelectionLinkLabel = label;
        mSelectionLinkAllowed = allowed;
        mSelectionLinkAction = action;
    }

    private static final String TEXT_FRAGMENT_SCRIPT = """
            (() => {
              const selection = window.getSelection();
              if (!selection || selection.rangeCount !== 1 || selection.isCollapsed ||
                  !document.body) return null;
              const range = selection.getRangeAt(0);
              const element = range.commonAncestorContainer.nodeType === 1 ?
                  range.commonAncestorContainer : range.commonAncestorContainer.parentElement;
              if (!element || element.closest('input,textarea,[contenteditable=true]')) return null;
              const normalize = value => value.replace(/\\s+/g, ' ').trim();
              const text = normalize(selection.toString());
              if (!text || text.length > 1024) return null;
              const body = normalize(document.body.innerText).toLowerCase();
              const needle = text.toLowerCase();
              const first = body.indexOf(needle);
              if (first === -1) return null;
              if (body.indexOf(needle, first + 1) === -1) return {text, prefix:'', suffix:''};
              const before = document.createRange();
              before.selectNodeContents(document.body);
              before.setEnd(range.startContainer, range.startOffset);
              const after = document.createRange();
              after.selectNodeContents(document.body);
              after.setStart(range.endContainer, range.endOffset);
              const prefix = normalize(before.toString()).split(' ').slice(-4).join(' ');
              const suffix = normalize(after.toString()).split(' ').slice(0,4).join(' ');
              if (prefix.length > 120 || suffix.length > 120 || !prefix || !suffix) return null;
              const match = (prefix + ' ' + text + ' ' + suffix).toLowerCase();
              const index = body.indexOf(match);
              if (index === -1 || body.indexOf(match, index + 1) !== -1) return null;
              return {text, prefix, suffix};
            })()
            """;

    private static String encodeTextFragment(String value) {
        return Uri.encode(value).replace("-", "%2D");
    }

    @Override
    public void requestTextFragmentSelector(Consumer<@Nullable String> callback) {
        String url = getLastCommittedPageUrl();
        if (url == null) {
            callback.accept(null);
            return;
        }
        evaluatePageScript(url, TEXT_FRAGMENT_SCRIPT, result -> {
            String selector = null;
            if (result != null && result.length() <= 12_000) {
                try {
                    Object value = new JSONTokener(result).nextValue();
                    if (value instanceof JSONObject data) {
                        String text = data.optString("text");
                        String prefix = data.optString("prefix");
                        String suffix = data.optString("suffix");
                        if (!text.isEmpty() && text.length() <= 1024
                                && prefix.length() <= 120 && suffix.length() <= 120) {
                            selector = (prefix.isEmpty() ? "" : encodeTextFragment(prefix) + "-,")
                                    + encodeTextFragment(text)
                                    + (suffix.isEmpty() ? "" : ",-" + encodeTextFragment(suffix));
                        }
                    }
                } catch (JSONException e) {
                    selector = null;
                }
            }
            callback.accept(selector);
        });
    }

    private final class SessionView extends WebView {
        private final WebViewDesktopSite mDesktopSite;
        private @Nullable ActionMode mTextActionMode;
        private final int mTouchSlop;
        private float mDownX;
        private float mDownY;
        private boolean mTrackingTouch;
        private boolean mVerticalDrag;
        private boolean mReportedScroll;
        private @Nullable PortableHistory mImported;
        private @Nullable String mReadingUrl;
        private int mReadingOffset;
        private long mReadingDeadline;
        private boolean mLinkTouch;
        private int mLinkTouchGeneration;
        private int mLinkTouchXDp;
        private int mLinkTouchYDp;

        SessionView(Context context) {
            super(context);
            mDesktopSite = new WebViewDesktopSite(getSettings());
            mTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        private void restoreReadingPosition(String url) {
            if (mReadingUrl == null || !mReadingUrl.equals(url) || mReadingDeadline != 0) return;
            mReadingDeadline = SystemClock.uptimeMillis() + 3000;
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (mReadingUrl != null && mReadingDeadline != 0 && this == mView) {
                if (getScrollY() != 0 || !mReadingUrl.equals(getUrl())
                        || SystemClock.uptimeMillis() > mReadingDeadline) {
                    mReadingUrl = null;
                } else if (getVerticalScrollPosition().maximum() >= mReadingOffset) {
                    mReadingUrl = null;
                    scrollTo(getScrollX(), mReadingOffset);
                }
            }
            super.onDraw(canvas);
        }

        @Override
        public @Nullable ActionMode startActionMode(ActionMode.Callback callback) {
            mTextActionMode = super.startActionMode(selectionCallback(callback));
            return mTextActionMode;
        }

        @Override
        public @Nullable ActionMode startActionMode(ActionMode.Callback callback, int type) {
            mTextActionMode = super.startActionMode(selectionCallback(callback), type);
            return mTextActionMode;
        }

        private ActionMode.Callback selectionCallback(ActionMode.Callback callback) {
            if (mSelectionLinkAction == null) return callback;
            return new ActionMode.Callback2() {
                private boolean updateMenu(Menu menu) {
                    String label = mSelectionLinkLabel;
                    String url = getLastCommittedPageUrl();
                    boolean hasCopy = menu.findItem(android.R.id.copy) != null;
                    boolean hasEdit = menu.findItem(android.R.id.cut) != null
                            || menu.findItem(android.R.id.paste) != null;
                    CharSequence copy = getResources().getText(android.R.string.copy);
                    CharSequence cut = getResources().getText(android.R.string.cut);
                    CharSequence paste = getResources().getText(android.R.string.paste);
                    for (int i = 0; i < menu.size(); i++) {
                        CharSequence title = menu.getItem(i).getTitle();
                        hasCopy |= TextUtils.equals(title, copy);
                        hasEdit |= TextUtils.equals(title, cut) || TextUtils.equals(title, paste);
                    }
                    boolean allowed = label != null && url != null && mSelectionLinkAllowed.test(url)
                            && hasCopy && !hasEdit;
                    MenuItem current = menu.findItem(mSelectionLinkMenuId);
                    if (allowed && label != null && current == null) {
                        menu.add(Menu.NONE, mSelectionLinkMenuId, 100, label);
                        return true;
                    }
                    if (!allowed && current != null) {
                        menu.removeItem(mSelectionLinkMenuId);
                        return true;
                    }
                    return false;
                }

                @Override
                public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                    boolean created = callback.onCreateActionMode(mode, menu);
                    if (created) updateMenu(menu);
                    return created;
                }

                @Override
                public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                    boolean changed = callback.onPrepareActionMode(mode, menu);
                    return updateMenu(menu) || changed;
                }

                @Override
                public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                    Runnable action = mSelectionLinkAction;
                    if (action != null && item.getItemId() == mSelectionLinkMenuId) {
                        action.run();
                        return true;
                    }
                    return callback.onActionItemClicked(mode, item);
                }

                @Override
                public void onDestroyActionMode(ActionMode mode) {
                    if (mTextActionMode == mode) mTextActionMode = null;
                    callback.onDestroyActionMode(mode);
                }

                @Override
                public void onGetContentRect(ActionMode mode, View view, Rect outRect) {
                    if (callback instanceof ActionMode.Callback2 callback2) {
                        callback2.onGetContentRect(mode, view, outRect);
                    } else {
                        super.onGetContentRect(mode, view, outRect);
                    }
                }
            };
        }

        private void finishTextActionMode() {
            var actionMode = mTextActionMode;
            mTextActionMode = null;
            if (actionMode != null) actionMode.finish();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    mReadingUrl = null;
                    finishDrag();
                    mTrackingTouch =
                            this == mView
                                    && mVisibility == PageVisibility.VISIBLE
                                    && isAttachedToWindow();
                    mDownX = event.getRawX();
                    mDownY = event.getRawY();
                    mLinkTouchGeneration++;
                    mLinkTouch = mTrackingTouch;
                    float density = getResources().getDisplayMetrics().density;
                    mLinkTouchXDp = Math.round(event.getX() / density);
                    mLinkTouchYDp = Math.round(event.getY() / density);
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (mTrackingTouch && !mVerticalDrag) {
                        float x = Math.abs(event.getRawX() - mDownX);
                        float y = Math.abs(event.getRawY() - mDownY);
                        if (Math.max(x, y) > mTouchSlop) {
                            cancelLinkContextMenu();
                            mVerticalDrag = y > x;
                            mTrackingTouch = mVerticalDrag;
                        }
                    }
                }
                case MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                    cancelLinkContextMenu();
                    finishDrag();
                }
                default -> {}
            }
            boolean handled = super.onTouchEvent(event);
            if (handled && event.getActionMasked() == MotionEvent.ACTION_DOWN) recordUserInteraction();
            if (event.getActionMasked() == MotionEvent.ACTION_UP) mLinkTouch = false;
            if (!handled || event.getActionMasked() == MotionEvent.ACTION_UP) finishDrag();
            return handled;
        }

        @Override
        public boolean onGenericMotionEvent(MotionEvent event) {
            boolean handled = super.onGenericMotionEvent(event);
            if (handled && event.getActionMasked() == MotionEvent.ACTION_SCROLL) recordUserInteraction();
            return handled;
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            boolean handled = super.dispatchKeyEvent(event);
            if (handled && event.getAction() == KeyEvent.ACTION_DOWN && !event.isSystem()) {
                recordUserInteraction();
            }
            return handled;
        }

        private void recordUserInteraction() {
            if (this != mView || mVisibility != PageVisibility.VISIBLE) return;
            mReadingUrl = null;
            mCredentialInteraction.recordUserInteraction();
            mAutofillInteraction.recordUserInteraction();
            var interactions = mTabInteractions;
            if (interactions != null) interactions.recordUserInteraction();
        }

        private boolean showLinkContextMenu() {
            String pageUrl = getUrl();
            if (!mLinkTouch
                    || pageUrl == null
                    || !isWebUrl(pageUrl)
                    || !canReportLinkContextMenu(pageUrl, mLinkTouchGeneration)) {
                return false;
            }
            var hit = getHitTestResult();
            int type = hit.getType();
            if (type != HitTestResult.SRC_ANCHOR_TYPE
                    && type != HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                    && type != HitTestResult.PHONE_TYPE
                    && type != HitTestResult.EMAIL_TYPE) {
                return false;
            }
            String hitLink = type == HitTestResult.SRC_ANCHOR_TYPE ? hit.getExtra() : null;
            if (type == HitTestResult.SRC_ANCHOR_TYPE && !isContextMenuLink(hitLink)) {
                return false;
            }
            int generation = mLinkTouchGeneration;
            mLinkTouch = false;
            requestFocusNodeHref(
                    new Handler(
                                    Looper.getMainLooper(),
                                    message -> {
                                        reportLinkContextMenu(
                                                pageUrl, generation, hitLink, message.getData());
                                        return true;
                                    })
                            .obtainMessage());
            return true;
        }

        private void reportLinkContextMenu(
                String pageUrl, int generation, @Nullable String hitLink, Bundle data) {
            if (!canReportLinkContextMenu(pageUrl, generation)) return;
            String href = hitLink == null ? data.getString("url") : hitLink;
            if (href == null || !isContextMenuLink(href)) return;
            mLoadObserver.onPageLinkContextMenuRequested(
                    new PageLinkContextMenu(
                            this, pageUrl, href, data.getString("title", ""),
                            mLinkTouchXDp, mLinkTouchYDp));
        }

        private boolean canReportLinkContextMenu(String pageUrl, int generation) {
            return this == mView
                    && mVisibility == PageVisibility.VISIBLE
                    && isShown()
                    && isAttachedToWindow()
                    && mLoadingUrl == null
                    && mPendingUrl == null
                    && generation == mLinkTouchGeneration
                    && pageUrl.equals(getUrl());
        }

        private void cancelLinkContextMenu() {
            mLinkTouchGeneration++;
            mLinkTouch = false;
        }

        @Override
        protected void onScrollChanged(int x, int y, int previousX, int previousY) {
            super.onScrollChanged(x, y, previousX, previousY);
            if (this != mView || y == previousY) return;
            if (mVerticalDrag) {
                mReportedScroll = true;
                mLoadObserver.onPageVerticalScroll(y - previousY);
            }
            if (mTabInteractions != null) mLoadObserver.onPageScrollOffsetChanged();
        }

        VerticalScrollPosition getVerticalScrollPosition() {
            return new VerticalScrollPosition(
                    getScrollY(),
                    Math.max(0, computeVerticalScrollRange() - computeVerticalScrollExtent()));
        }

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility != View.VISIBLE) {
                cancelLinkContextMenu();
                finishDrag();
            }
            if (this == mView) updateThemeColorObservation();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            post(
                    () -> {
                        showDeferredJavaScriptAlert(this);
                        if (this == mView) updateThemeColorObservation();
                    });
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (this == mView) updateThemeColorObservation();
        }

        @Override
        protected void onConfigurationChanged(Configuration configuration) {
            super.onConfigurationChanged(configuration);
            if (this == mView) refreshRenderingPreferences();
        }

        @Override
        protected void onDetachedFromWindow() {
            finishTextActionMode();
            cancelLinkContextMenu();
            finishDrag();
            if (this == mView) {
                mJavaScriptDialogs.hideTabDialog();
                mPageThemeColor.suspend();
            }
            super.onDetachedFromWindow();
        }

        private void finishDrag() {
            boolean wasReporting = mReportedScroll;
            mTrackingTouch = false;
            mVerticalDrag = false;
            mReportedScroll = false;
            if (wasReporting && this == mView) mLoadObserver.onPageVerticalScrollEnded();
        }
    }

    private static boolean isContextMenuLink(@Nullable String url) {
        if (url == null) return false;
        var uri = Uri.parse(url);
        if (isWebUrl(url)) return uri.getHost() != null && uri.getEncodedUserInfo() == null;
        String scheme = uri.getScheme();
        String address = uri.getEncodedSchemeSpecificPart();
        return ("tel".equalsIgnoreCase(scheme) || "mailto".equalsIgnoreCase(scheme))
                && uri.isOpaque() && address != null && !address.isEmpty();
    }

    private void onDownloadRequested(WebView view, PageDownloadRequest request) {
        if (view != mView) return;
        String url = request.url();
        if (url.equals(mPendingUrl) || url.equals(mLoadingUrl)) {
            boolean wasLoading = mLoadingUrl != null;
            mLoadingUrl = null;
            finishNavigation();
            finishUncommittedNavigation(false);
            updateThemeColorObservation();
            if (wasLoading && mLoadingUrl == null) mLoadObserver.onLoadStopped();
        }
        if (view == mView) mLoadObserver.onPageDownloadRequested(request);
    }

    @SuppressWarnings("deprecation")
    private final class SessionNavigationListener implements NavigationListener {
        private final WebView mSource;

        SessionNavigationListener(WebView source) {
            mSource = source;
        }

        @Override
        public void onNavigationStarted(Navigation navigation) {
            if (mSource == mView && !isOpaqueDocument(navigation.getUrl())) {
                if (!navigation.isSameDocument()) {
                    mPageThemeColor.suspend();
                    mFileChooser.cancel();
                    mPermissionRequests.cancelAll();
                }
                mLoadObserver.onPrimaryNavigationStarted(
                        visibleNavigation(snapshot(navigation, false)));
            }
        }

        @Override
        public void onNavigationCompleted(Navigation navigation) {
            if (mSource == mView && !isOpaqueDocument(navigation.getUrl())) {
                PrimaryPageNavigation event = snapshot(navigation, true);
                if (event.url().equals(mPendingUrl)) {
                    if (event.committed()) mPendingUrl = null;
                    else if (mLoadingUrl == null) finishNavigation();
                }
                HistoryTraversal traversal = mHistoryTraversal;
                if (traversal != null
                        && (event.back()
                                || event.forward()
                                || event.url().equals(traversal.url()))) {
                    mHistoryTraversal = null;
                }
                publishPrimaryNavigationFinished(event);
            }
        }

        private PrimaryPageNavigation snapshot(Navigation navigation, boolean completed) {
            boolean errorPage = completed && navigation.didCommitErrorPage();
            boolean failed =
                    completed
                            && (errorPage
                                    || mPageSecurity.wasCertificateRejected(navigation.getUrl()));
            if (completed && !failed) {
                if (WebViewFeature.isFeatureSupported(
                        WebViewFeature.NAVIGATION_GET_WEB_RESOURCE_ERROR)) {
                    failed = navigation.getWebResourceError() != null;
                }
            }
            return new PrimaryPageNavigation(
                    navigation.getUrl(),
                    navigation.isSameDocument(),
                    completed && navigation.didCommit(),
                    errorPage,
                    failed,
                    navigation.isBack(),
                    navigation.isForward());
        }
    }

    private final class SessionClient extends WebViewClient {
        private final boolean mUseLegacyNavigation;

        private record MainFrameRequest(
                String url, boolean get, boolean unreplayableCredentials, boolean headersObserved,
                boolean gesture, PageDownloadRequest.@Nullable RequestCookies cookies) {}

        private final AtomicReference<@Nullable MainFrameRequest> mMainFrameRequest =
                new AtomicReference<>();

        SessionClient(boolean useLegacyNavigation) {
            mUseLegacyNavigation = useLegacyNavigation;
        }

        private static boolean hasUnreplayableCredentialHeaders(Set<String> names) {
            for (String name : names) {
                if (name.equalsIgnoreCase("Authorization")
                        || name.equalsIgnoreCase("Proxy-Authorization")) {
                    return true;
                }
            }
            return false;
        }

        private static PageDownloadRequest.@Nullable RequestCookies observedCookies(
                @Nullable Map<String, String> headers) {
            if (headers == null) return null;
            for (var header : headers.entrySet()) {
                if (header.getKey().equalsIgnoreCase("Cookie") && header.getValue() != null) {
                    return new PageDownloadRequest.RequestCookies(header.getValue());
                }
            }
            return null;
        }

        private void observeMainFrameRequest(WebResourceRequest request) {
            String url = request.getUrl().toString();
            if (!request.isForMainFrame()) {
                mMainFrameRequest.updateAndGet(
                        previous -> previous != null && previous.url().equals(url)
                                ? new MainFrameRequest(url, false, true, false, false, null)
                                : previous);
                return;
            }
            boolean get = "GET".equals(request.getMethod()) && isWebUrl(url);
            @Nullable Map<String, String> headers = request.getRequestHeaders();
            boolean credentials = headers != null && hasUnreplayableCredentialHeaders(headers.keySet());
            var cookies = observedCookies(headers);
            mMainFrameRequest.updateAndGet(
                    previous -> {
                        if (previous != null && previous.url().equals(url)) {
                            boolean cookiesChanged = previous.cookies() != null && cookies != null
                                    && !previous.cookies().header().equals(cookies.header());
                            return new MainFrameRequest(
                                    url,
                                    previous.get() && get,
                                    previous.unreplayableCredentials() || credentials || cookiesChanged,
                                    previous.headersObserved() || headers != null,
                                    previous.gesture() || request.hasGesture(),
                                    cookies != null ? cookies : previous.cookies());
                        }
                        return new MainFrameRequest(url, get, credentials, headers != null,
                                request.hasGesture(), cookies);
                    });
        }

        @Override
        public @Nullable WebResourceResponse shouldInterceptRequest(
                WebView view, WebResourceRequest request) {
            observeMainFrameRequest(request);
            return super.shouldInterceptRequest(view, request);
        }

        private PageDownloadRequest downloadRequest(
                String url,
                @Nullable String userAgent,
                @Nullable String disposition,
                @Nullable String mimeType,
                long length) {
            @Nullable MainFrameRequest observed = mMainFrameRequest.getAndSet(null);
            boolean confirmedGet = observed != null
                    && observed.url().equals(url)
                    && observed.get()
                    && !mNetworkBlocked;
            boolean credentials = observed == null || !observed.headersObserved()
                    || observed.unreplayableCredentials();
            PageDownloadRequest.@Nullable RequestCookies cookies = null;
            if (confirmedGet && observed != null && !credentials) {
                cookies = observed.cookies() == null ? getCookiesForExplicitDownload(url) : observed.cookies();
                if (cookies == null) {
                    credentials = true;
                } else if (!cookies.header().isEmpty()) {
                    credentials = true;
                    if (!observed.gesture() || !"https".equals(Uri.parse(url).getScheme())) {
                        cookies = null;
                    }
                }
            }
            return new PageDownloadRequest(
                    url,
                    userAgent,
                    disposition,
                    mimeType,
                    length,
                    confirmedGet,
                    credentials,
                    observed != null && observed.gesture(),
                    cookies);
        }

        @Override
        public boolean shouldOverrideKeyEvent(WebView view, KeyEvent event) {
            return view == mView
                    && view.hasFocus()
                    && view.hasWindowFocus()
                    && mLoadObserver.onPageKeyEvent(event);
        }

        @Override
        public void onUnhandledKeyEvent(WebView view, KeyEvent event) {
            if (view != mView || !view.hasFocus() || !view.hasWindowFocus()) return;
            if (!mLoadObserver.onPageUnhandledKeyEvent(event)) {
                super.onUnhandledKeyEvent(view, event);
            }
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            String scheme = request.getUrl().getScheme();
            boolean pageScheme = isPageNavigationScheme(scheme);
            if (view == mView && request.isForMainFrame()) {
                String url = request.getUrl().toString();
                if (isOpaqueDocument(url)
                        || mBrowserPageResolver.test(url)
                        || (url.startsWith(BROWSER_PAGE_ENTRY_PREFIX)
                                && !mBrowserPages.containsKey(url))) {
                    return true;
                }
                if (!request.isRedirect()) {
                    NavigationRequest external = mOpaqueNavigation;
                    if (external != null && external.url.equals(url)
                            && "GET".equals(request.getMethod())) {
                        applyPageContentSettings(view, url);
                        return false;
                    }
                    if (isOpaqueDocument(view.getUrl())) return true;
                }
                if (!request.isRedirect()) resetExternalNavigationChain();
                boolean handleRequest = !pageScheme || isWebUrl(url);
                if (handleRequest
                        && "GET".equalsIgnoreCase(request.getMethod())
                        && mVisibility == PageVisibility.VISIBLE
                        && view.getParent() != null
                        && mExternalNavigationInterceptor.test(
                                new PageExternalNavigation(
                                        url,
                                        mExternalNavigationChainId,
                                        request.isRedirect(),
                                        request.hasGesture(),
                                        mBrowserNavigationTransition))) {
                    finishExternalNavigation(view);
                    return true;
                }
                if (view != mView) return true;
                if (!pageScheme) {
                    if (request.isRedirect()) finishExternalNavigation(view);
                    return true;
                }
                resumeStoppedUrl(url);
                applyPageContentSettings(view, url);
                if (!request.isRedirect()) {
                    mDeferredUserAgentNavigation = null;
                    WebViewDesktopSite desktopSite = desktopSite(view);
                    if ("GET".equalsIgnoreCase(request.getMethod())
                            && isWebUrl(url)
                            && desktopSite.isSupported()
                            && desktopSite.isEnabled() != desktopSiteForUrl(url)) {
                        deferNavigationWithSiteUserAgent(view, url);
                        return true;
                    }
                }
                if (request.isRedirect() && mPendingUrl != null) {
                    mPendingUrl = url;
                }
                mExpectedGetNavigation = isWebUrl(url) && "GET".equals(request.getMethod()) ? url : null;
                observeMainFrameRequest(request);
            }
            return !pageScheme;
        }

        @Override
        public void onPageStarted(WebView view, String url, @Nullable Bitmap favicon) {
            if (view != mView || isOpaqueDocument(url) || url.equals(mStoppedLoadUrl)) return;
            if (view instanceof SessionView session && !url.equals(session.mReadingUrl)) {
                session.mReadingUrl = null;
            }
            mCredentialInteraction.onNavigationStarted(url);
            mAutofillInteraction.onNavigationStarted(url);
            if (mTabInteractions != null) mTabInteractions.onNewPage();
            cancelPageFullscreen();
            if (view != mView) return;
            if (!url.equals(mExpectedGetNavigation) && !url.equals(mPendingUrl)) {
                resetExternalNavigationChain();
            }
            mRecentSnapshotUrl = url.equals(mExpectedGetNavigation) ? url : null;
            mExpectedGetNavigation = null;
            mCaptureVersion++;
            resetPagePresentation(true);
            if (view != mView) return;
            cancelHttpAuth();
            finishPagePrint();
            ((SessionView) view).cancelLinkContextMenu();
            mJavaScriptDialogs.cancel();
            if (view != mView) return;
            boolean wasLoading = mLoadingUrl != null;
            mPageThemeColor.suspend();
            mPendingUrl = url;
            mLoadingUrl = url;
            refreshPageAudio();
            applyAutoDarkening(view, url);
            applyPageContentSettings(view, url);
            mFileChooser.cancel();
            mPermissionRequests.cancelAll();
            notifySecurityStateChanged();
            if (view != mView || !url.equals(mLoadingUrl)) return;
            if (!wasLoading) mLoadObserver.onLoadStarted(true);
            if (view == mView && url.equals(mLoadingUrl)) {
                WebViewFindSession previousFind = mFindSession;
                mLoadObserver.onPageLoadStarted(visibleUrl(url));
                if (previousFind != null && previousFind == mFindSession) {
                    previousFind.stopFinding(true);
                    previousFind.destroy();
                }
            }
            if (mUseLegacyNavigation && view == mView && url.equals(mLoadingUrl)) {
                finishUncommittedNavigation(true);
                if (view != mView || !url.equals(mLoadingUrl)) return;
                mLegacyFailedUrl = null;
                mLegacyNavigation = legacyNavigation(url, false, false, false);
                mLoadObserver.onPrimaryNavigationStarted(visibleNavigation(mLegacyNavigation));
            }
        }

        @Override
        public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            if (view != mView || isOpaqueDocument(url)) return;
            mSoundCommittedUrl = visibleUrl(url);
            refreshPageAudio();
            if (!mUseLegacyNavigation) return;
            PrimaryPageNavigation started = mLegacyNavigation;
            boolean errorPage = url.equals(mLegacyFailedUrl);
            boolean sameDocument =
                    started == null && mLegacyHasCommitted && !isReload && !errorPage;
            PrimaryPageNavigation navigation = legacyNavigation(url, sameDocument, true, errorPage);
            mLegacyHasCommitted = true;
            mLegacyNavigation = null;
            if (url.equals(mPendingUrl)) mPendingUrl = null;
            if (errorPage) mLegacyFailedUrl = null;
            mHistoryTraversal = null;
            if (started == null) {
                mLoadObserver.onPrimaryNavigationStarted(
                        visibleNavigation(
                                new PrimaryPageNavigation(
                                        url,
                                        sameDocument,
                                        false,
                                        false,
                                        false,
                                        navigation.back(),
                                        navigation.forward())));
            }
            if (view == mView) publishPrimaryNavigationFinished(navigation);
        }

        @Override
        public void onPageCommitVisible(WebView view, String url) {
            if (view != mView || isOpaqueDocument(url)) return;
            if (view instanceof SessionView session) session.restoreReadingPosition(url);
            mMainFrameRequest.updateAndGet(request ->
                    request != null && request.url().equals(url) ? null : request);
            resetExternalNavigationChain();
            if (!url.equals(mStoppedLoadUrl)) mStoppedLoadUrl = null;
            if (url.equals(mPendingUrl)) mPendingUrl = null;
            mSoundCommittedUrl = visibleUrl(url);
            refreshPageAudio();
            applyPageZoom(view, url);
            notifySecurityStateChanged();
            updateThemeColorObservation();
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (view != mView
                    || isOpaqueDocument(url)
                    || (mPendingUrl != null && !url.equals(mPendingUrl))) return;
            if (view instanceof SessionView session) session.restoreReadingPosition(url);
            if (mUseLegacyNavigation
                    && mLegacyNavigation != null
                    && url.equals(mLegacyNavigation.url())
                    && !url.equals(mLegacyFailedUrl)) {
                finishUncommittedNavigation(false);
            }
            if (view != mView) return;
            if (url.equals(mLoadingUrl)) completePageLoad(url, false);
            else if (mLoadingUrl == null) finishNavigation();
            if (view == mView) {
                applyPageZoom(view, url);
                notifySecurityStateChanged();
                updateThemeColorObservation();
                if (getReaderSource(url) == view && mReaderPage == null) {
                    WebViewProfileSessions.getInstance(mWindowContext)
                            .getSiteData(mProfileName, mPrivateProfile != null)
                            .observePage(view, url);
                }
                if (mJavaScriptPolicy.test(url) && view.getSettings().getJavaScriptEnabled()) {
                    WebViewSiteVideo.attach(WebViewPageSession.this, url);
                }
                mCredentialInteraction.onPageFinished(view, url);
                mAutofillInteraction.onPageFinished(view, url);
            }
        }

        @Override
        public void onReceivedHttpError(
                WebView view, WebResourceRequest request, WebResourceResponse response) {
            if (view == mView && request.isForMainFrame()) mAutofillInteraction.invalidate();
            super.onReceivedHttpError(view, request, response);
        }

        @Override
        public void onReceivedError(
                WebView view, WebResourceRequest request, WebResourceError error) {
            if (view != mView || !request.isForMainFrame()) return;
            String url = request.getUrl().toString();
            if (error.getErrorCode() == ERROR_FAILED_SSL_HANDSHAKE) {
                mPageSecurity.onCertificateRejected(url);
            }
            if (Objects.equals(url, mPendingUrl)
                    || (mPendingUrl == null && url.equals(mLoadingUrl))) {
                if (isOfflineGet(view, request, error.getErrorCode())) {
                    mOfflineFailureUrl = url;
                    mLoadObserver.onPageLoadFailedOffline(url, ++mOfflineFailureId);
                }
                if (mUseLegacyNavigation) mLegacyFailedUrl = url;
                completePageLoad(url, true);
            }
        }

        private boolean isOfflineGet(WebView view, WebResourceRequest request, int error) {
            if (mNetworkBlocked
                    || mVisibility != PageVisibility.VISIBLE
                    || !"GET".equals(request.getMethod())
                    || !isWebUrl(request.getUrl().toString())
                    || (error != ERROR_HOST_LOOKUP && error != ERROR_CONNECT)) {
                return false;
            }
            var connectivity = view.getContext().getSystemService(ConnectivityManager.class);
            try {
                return connectivity != null && connectivity.getActiveNetwork() == null;
            } catch (SecurityException missingNetworkStatePermission) {
                return false;
            }
        }

        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            String url = error.getUrl();
            if (view == mView && url != null) mPageSecurity.onCertificateRejected(url);
            handler.cancel();
            if (view != mView || url == null || !url.equals(mPendingUrl)) return;
            if (mUseLegacyNavigation) {
                mLegacyFailedUrl = url;
                if (mLegacyNavigation == null) {
                    mLegacyNavigation = legacyNavigation(url, false, false, false);
                    mLoadObserver.onPrimaryNavigationStarted(visibleNavigation(mLegacyNavigation));
                }
                if (view != mView || !url.equals(mPendingUrl)) return;
                finishUncommittedNavigation(true);
            }
            if (view == mView && url.equals(mPendingUrl)) completePageLoad(url, true);
        }

        @Override
        public void onReceivedHttpAuthRequest(
                WebView view, HttpAuthHandler handler, @Nullable String host, @Nullable String realm) {
            mMainFrameRequest.updateAndGet(
                    previous -> previous == null ? null : new MainFrameRequest(
                            previous.url(), previous.get(), true,
                            previous.headersObserved(), previous.gesture(), null));
            if (view != mView
                    || mNetworkBlocked
                    || mVisibility != PageVisibility.VISIBLE
                    || !view.isAttachedToWindow()
                    || host == null
                    || host.isEmpty()
                    || mHttpAuth != null) {
                handler.cancel();
                return;
            }
            String page = mLoadingUrl;
            if (page == null) page = mPendingUrl;
            if (page == null) page = view.getUrl();
            Uri uri = page == null ? Uri.EMPTY : Uri.parse(page);
            boolean insecure =
                    "http".equalsIgnoreCase(uri.getScheme()) && host.equalsIgnoreCase(uri.getHost());
            var pending = new PendingHttpAuth(handler, host, insecure);
            mHttpAuth = pending;
            mLoadObserver.onPageHttpAuthRequested(pending.mRequest);
        }

        @Override
        public void onSafeBrowsingHit(
                WebView view,
                WebResourceRequest request,
                int threatType,
                SafeBrowsingResponse callback) {
            if (view == mView && request.isForMainFrame()) {
                mPageSecurity.onUnsafeNavigation(request.getUrl().toString(), threatType);
            }
            super.onSafeBrowsingHit(view, request, threatType, callback);
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            if (view == mView) {
                mJavaScriptDialogs.abandon();
                releaseActiveView();
            } else destroyPreparedView(view);
            return true;
        }
    }

    private void publishPrimaryNavigationFinished(PrimaryPageNavigation navigation) {
        var imported = mImportedHistory;
        if (imported != null && mView != null) {
            if (navigation.committed()) {
                String url = visibleUrl(navigation.url());
                if (isWebUrl(url) || mBrowserPageResolver.test(url)) {
                    boolean traversal = imported.traversing();
                    int previous = imported.index();
                    imported.commit(url,mView.copyBackForwardList().getCurrentIndex());
                    if (imported.index() != previous && traversal) {
                        navigation = new PrimaryPageNavigation(navigation.url(),navigation.sameDocument(),
                                true,navigation.errorPage(),navigation.failed(),imported.index() < previous,
                                imported.index() > previous,navigation.browserPage());
                    }
                } else {
                    mImportedHistory = null;
                }
            } else if (navigation.failed()) imported.cancel();
        }
        if (navigation.committed() && mView != null) {
            applyAutoDarkening(mView, navigation.url());
            if (!navigation.errorPage()) {
                applyPageZoom(mView, navigation.url());
                if (!navigation.failed() && !navigation.sameDocument()) {
                    mSitePermissions.onPageVisited(navigation.url());
                }
            }
        } else if (mPendingUrl == null && mLoadingUrl == null) {
            refreshRenderingPreferences();
        }
        mPageSecurity.onNavigationFinished(navigation);
        if (navigation.committed() && !navigation.sameDocument()) {
            mThemeDocumentError = navigation.errorPage();
            mPageThemeColor.clear();
        }
        boolean alreadyRestored =
                navigation.committed() && navigation.url().equals(mRestoredBrowserPageMarker);
        if (navigation.committed()) mRestoredBrowserPageMarker = null;
        if (!alreadyRestored) {
            mLoadObserver.onPrimaryNavigationFinished(visibleNavigation(navigation));
            WebView view = mView;
            if (navigation.committed() && !navigation.errorPage() && view != null) {
                var entry = view.copyBackForwardList().getCurrentItem();
                if (entry != null && navigation.url().equals(entry.getUrl())) {
                    Bitmap favicon = entry.getFavicon();
                    if (favicon != null) notifyFaviconChanged(entry.getUrl(), favicon);
                }
            }
        }
        notifySecurityStateChanged();
        updateThemeColorObservation();
    }

    private void notifyFaviconChanged(String url, Bitmap favicon) {
        if (!mClosed && !mThemeDocumentError && browserPageUrl(url) == null) {
            mLoadObserver.onPageFaviconChanged(url, favicon);
        }
    }

    private void updateThemeColorObservation() {
        WebView view = mView;
        if (view == null
                || mClosed
                || mVisibility != PageVisibility.VISIBLE
                || !view.isAttachedToWindow()
                || !view.isShown()
                || view.getWindowVisibility() != View.VISIBLE
                || mPendingUrl != null
                || mHistoryTraversal != null) {
            mPageThemeColor.suspend();
            return;
        }
        String url = getCurrentHistoryUrl();
        if (url == null || mThemeDocumentError || url.startsWith(BROWSER_PAGE_ENTRY_PREFIX)) {
            mPageThemeColor.clear();
            return;
        }
        mPageThemeColor.observe(view, url);
    }

    private PrimaryPageNavigation visibleNavigation(PrimaryPageNavigation navigation) {
        String url = navigation.url();
        if (!url.startsWith(BROWSER_PAGE_ENTRY_PREFIX)) return navigation;
        String browserUrl = browserPageUrl(url);
        return new PrimaryPageNavigation(
                browserUrl == null ? "about:blank" : browserUrl,
                browserUrl == null && navigation.sameDocument(),
                navigation.committed(),
                navigation.errorPage(),
                navigation.failed(),
                navigation.back(),
                navigation.forward(),
                browserUrl != null);
    }

    private String visibleUrl(String url) {
        if (isOpaqueDocument(url)) return "about:blank";
        if (!url.startsWith(BROWSER_PAGE_ENTRY_PREFIX)) return url;
        String browserUrl = browserPageUrl(url);
        return browserUrl == null ? "about:blank" : browserUrl;
    }

    private @Nullable String browserPageUrl(String url) {
        BrowserPageEntry page = mBrowserPages.get(url);
        return page != null && mBrowserPageResolver.test(page.url()) ? page.url() : null;
    }

    private Map<String, BrowserPageEntry> getBrowserPagesInHistory(
            WebBackForwardList history, Map<String, BrowserPageEntry> browserPages) {
        if (browserPages.isEmpty()) return Collections.emptyMap();
        Map<String, BrowserPageEntry> retained = new LinkedHashMap<>();
        for (int i = 0; i < history.getSize(); i++) {
            String marker = history.getItemAtIndex(i).getUrl();
            BrowserPageEntry page = browserPages.get(marker);
            if (page != null && mBrowserPageResolver.test(page.url())) {
                retained.put(marker, page);
            }
        }
        return retained;
    }

    private @Nullable String getPermissionRequestOrigin(View view) {
        if (view != mView
                || mVisibility != PageVisibility.VISIBLE
                || view.getParent() == null
                || mPendingUrl != null) return null;
        return getSitePermissionOrigin(mView);
    }

    private @Nullable String getSitePermissionOrigin(@Nullable WebView view) {
        String url = mPageSecurity.getVisibleDocumentUrl(view);
        if (url == null) return null;
        String origin = WebViewPermissionRequests.secureOrigin(url);
        if (origin != null
                && origin.startsWith("https://")
                && getSecurityLevel() != ConnectionSecurityLevel.SECURE) return null;
        return origin;
    }

    private void notifySecurityStateChanged() {
        int level = getSecurityLevel();
        int threat = getMaliciousContentStatus();
        if (level == mLastNotifiedSecurityLevel && threat == mLastNotifiedThreat) return;
        mLastNotifiedSecurityLevel = level;
        mLastNotifiedThreat = threat;
        mLoadObserver.onPageSecurityStateChanged();
    }

    private PrimaryPageNavigation legacyNavigation(
            String url, boolean sameDocument, boolean committed, boolean errorPage) {
        HistoryTraversal traversal = mHistoryTraversal;
        int offset = traversal != null && url.equals(traversal.url()) ? traversal.offset() : 0;
        return new PrimaryPageNavigation(
                url, sameDocument, committed, errorPage, errorPage, offset < 0, offset > 0);
    }

    private void finishUncommittedNavigation(boolean failed) {
        PrimaryPageNavigation navigation = mLegacyNavigation;
        mLegacyNavigation = null;
        if (navigation == null) return;
        mLoadObserver.onPrimaryNavigationFinished(
                visibleNavigation(
                        new PrimaryPageNavigation(
                                navigation.url(),
                                navigation.sameDocument(),
                                false,
                                false,
                                failed,
                                navigation.back(),
                                navigation.forward())));
    }

    private final class SessionChromeClient extends WebChromeClient {
        private final WebView mSource;
        private final Object mLocationRequest = new Object();

        SessionChromeClient(WebView source) {
            mSource = source;
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (mSource != mView
                    || !mSource.isAttachedToWindow()
                    || mVisibility != PageVisibility.VISIBLE
                    || getOfflineSurface() != null
                    || mFullscreenPage != null
                    || view.getParent() != null) {
                callback.onCustomViewHidden();
                return;
            }
            var fullscreen = new FullscreenPage(this, view, callback);
            mFullscreenPage = fullscreen;
            if (!mLoadObserver.onPageFullscreenRequested(view) && mFullscreenPage == fullscreen) {
                boolean exitRequested = mFullscreenExitRequested;
                mFullscreenPage = null;
                mFullscreenExitRequested = false;
                if (!exitRequested) callback.onCustomViewHidden();
            }
        }

        @Override
        public void onHideCustomView() {
            var fullscreen = mFullscreenPage;
            if (fullscreen != null && fullscreen.client() == this) {
                finishPageFullscreen(fullscreen);
            }
        }

        @Override
        public boolean onCreateWindow(
                WebView view, boolean dialog, boolean userGesture, Message result) {
            if (view != mView
                    || view.getParent() == null
                    || mVisibility != PageVisibility.VISIBLE
                    || mPendingUrl != null
                    || (!userGesture && (view.getUrl() == null || !mPopupPolicy.test(view.getUrl())))
                    || !(result.obj instanceof WebView.WebViewTransport transport)) {
                return false;
            }
            return new NewWindowSession().open(dialog, result, transport);
        }

        @Override
        public void onCloseWindow(WebView window) {
            if (window == mView && mOpenedByPage) mLoadObserver.onPageWindowCloseRequested();
        }

        @Override
        public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
            return showJavaScriptDialog(view, Type.ALERT, url, message, null, result);
        }

        @Override
        public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
            return showJavaScriptDialog(view, Type.CONFIRM, url, message, null, result);
        }

        @Override
        public boolean onJsPrompt(
                WebView view,
                String url,
                String message,
                String defaultValue,
                JsPromptResult result) {
            return showJavaScriptDialog(view, Type.PROMPT, url, message, defaultValue, result);
        }

        @Override
        public boolean onJsBeforeUnload(WebView view, String url, String message, JsResult result) {
            return showJavaScriptDialog(
                    view,
                    mReloading ? Type.BEFORE_RELOAD : Type.BEFORE_UNLOAD,
                    url,
                    message,
                    null,
                    result);
        }

        @Override
        public boolean onShowFileChooser(
                WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (view == mView
                    && mVisibility == PageVisibility.VISIBLE
                    && view.getParent() != null
                    && mPendingUrl == null) {
                mFileChooser.request(callback, params);
            } else {
                callback.onReceiveValue(null);
            }
            return true;
        }

        @Override
        public void onPermissionRequest(PermissionRequest request) {
            mPermissionRequests.requestMedia(mSource, request);
        }

        @Override
        public void onPermissionRequestCanceled(PermissionRequest request) {
            mPermissionRequests.cancel(request, false);
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(
                String origin, GeolocationPermissions.Callback callback) {
            mPermissionRequests.requestLocation(mSource, mLocationRequest, origin, callback);
        }

        @Override
        public void onGeolocationPermissionsHidePrompt() {
            mPermissionRequests.cancel(mLocationRequest, false);
        }

        @Override
        public void onProgressChanged(WebView view, int progress) {
            if (view == mView && mLoadingUrl != null) {
                mLoadObserver.onPageLoadProgressChanged(progress / 100f);
            }
        }

        @Override
        public void onReceivedTitle(WebView view, String title) {
            if (view == mView && !isOpaqueDocument(view.getUrl())) {
                mLoadObserver.onPageTitleChanged(view.getUrl(), title);
            }
        }

        @Override
        public void onReceivedIcon(WebView view, @Nullable Bitmap icon) {
            if (view != mView || icon == null) return;
            String url = getCurrentHistoryUrl();
            if (url != null && url.equals(view.getUrl())) notifyFaviconChanged(url, icon);
        }
    }

    private boolean showJavaScriptDialog(
            WebView view,
            Type kind,
            @Nullable String url,
            String message,
            @Nullable String initialValue,
            JsResult result) {
        boolean beforeUnload = kind == Type.BEFORE_UNLOAD || kind == Type.BEFORE_RELOAD;
        Runnable onCancel =
                () -> {
                    if (view == mView) {
                        finishNavigation();
                        mHistoryTraversal = null;
                        refreshRenderingPreferences();
                        updateThemeColorObservation();
                    }
                };
        if (view != mView
                || mClosed
                || mLoadObserver.suppressPageJavaScriptDialogs()
                || (beforeUnload && !hasHostWindow())) {
            if (beforeUnload) onCancel.run();
            WebViewJavaScriptDialogs.reply(result, kind, null);
        } else if (!beforeUnload
                && (mVisibility != PageVisibility.VISIBLE || !view.isAttachedToWindow())) {
            if (kind == Type.ALERT) {
                mJavaScriptDialogs.deferAlert(view.getUrl(), url, message, result);
            } else {
                WebViewJavaScriptDialogs.reply(result, kind, null);
            }
        } else {
            mJavaScriptDialogs.show(
                    kind, view.getUrl(), url, message, initialValue, result, onCancel);
        }
        return true;
    }

    private void showDeferredJavaScriptAlert(WebView view) {
        if (view == mView && mVisibility == PageVisibility.VISIBLE && view.isShown()) {
            mJavaScriptDialogs.showDeferredAlert();
        }
    }

    private void completePageLoad(String url, boolean failed) {
        boolean wasLoading = mLoadingUrl != null;
        mLoadingUrl = null;
        finishNavigation();
        if (failed) {
            mCredentialInteraction.invalidate();
            mAutofillInteraction.invalidate();
            mLoadObserver.onPageLoadFailed(visibleUrl(url));
        } else {
            mLoadObserver.onPageLoadFinished(visibleUrl(url));
        }
        if (wasLoading && mLoadingUrl == null) mLoadObserver.onLoadStopped();
    }

    private static @Nullable String providerPackageName() {
        var provider = WebView.getCurrentWebViewPackage();
        return provider == null ? null : provider.packageName;
    }

    private void finishNavigation() {
        mPendingUrl = null;
        mOpaqueNavigation = null;
        refreshPageAudio();
        resetExternalNavigationChain();
        mReloading = false;
        WebView view = mView;
        if (view != null && mCacheModeBeforeReload != null) {
            view.getSettings().setCacheMode(mCacheModeBeforeReload);
        }
        mCacheModeBeforeReload = null;
    }

    private void resetExternalNavigationChain() {
        mExternalNavigationChainId++;
        mBrowserNavigationTransition = null;
    }

    private void finishExternalNavigation(WebView view) {
        if (view != mView) return;
        boolean wasLoading = mLoadingUrl != null;
        mLoadingUrl = null;
        mExpectedGetNavigation = null;
        mDeferredUserAgentNavigation = null;
        finishNavigation();
        finishUncommittedNavigation(false);
        updateThemeColorObservation();
        if (wasLoading && mLoadingUrl == null) mLoadObserver.onLoadStopped();
    }

    private static boolean isPageNavigationScheme(@Nullable String scheme) {
        if (scheme == null) return true;
        return switch (scheme.toLowerCase(Locale.ROOT)) {
            case "http", "https", "about", "blob", "data", "javascript" -> true;
            default -> false;
        };
    }

    private static boolean isOpaqueDocument(@Nullable String url) {
        return url != null && url.startsWith(OPAQUE_DOCUMENT_PREFIX);
    }

    private static String createOpaqueDocumentUrl(String destination, boolean useScript) {
        String document = "<!doctype html><meta name=referrer content=no-referrer>";
        if (useScript) {
            String scriptUrl = JSONObject.quote(destination).replace("<", "\\u003c");
            document += "<meta http-equiv=Content-Security-Policy "
                    + "content=\"default-src 'none'; script-src 'unsafe-inline'; base-uri 'none'\">"
                    + "<script>location.replace(" + scriptUrl + ");</script>";
        } else {
            document += "<meta http-equiv=Content-Security-Policy content=\"default-src 'none';"
                    + " base-uri 'none'\"><meta http-equiv=refresh content=\"0;url="
                    + TextUtils.htmlEncode(destination) + "\">";
        }
        return OPAQUE_DOCUMENT_PREFIX + UUID.randomUUID() + ";charset=utf-8," + Uri.encode(document);
    }

    private static NavigationRequest urlRequest(String url) {
        return new NavigationRequest(url, 0, 0, null, null, true);
    }

    @Override
    public void navigate(NavigationRequest request) {
        WebView view = mView;
        if (view == null) throw new IllegalStateException("No WebView page is attached");
        boolean browserPage = mBrowserPageResolver.test(request.url);
        if (request.url.startsWith(BROWSER_PAGE_ENTRY_PREFIX)
                || isOpaqueDocument(request.url)
                || (browserPage && !isBrowserPageRequest(request))) {
            throw new IllegalArgumentException("Unsupported browser page request");
        }
        Map<String, String> headers = browserPage ? Collections.emptyMap() : validate(request);
        cancelPageFullscreen();
        resetPagePresentation(true);
        if (view != mView) return;
        resetCaptureNavigation();
        cancelHttpAuth();
        finishPagePrint();
        mDeferredUserAgentNavigation = null;
        mJavaScriptDialogs.cancel();
        byte[] postData = request.copyPostData();
        String url = request.url;
        if (browserPage) {
            var history = getBrowserPagesInHistory(view.copyBackForwardList(), mBrowserPages);
            mBrowserPages.clear();
            mBrowserPages.putAll(history);
            url = BROWSER_PAGE_ENTRY_PREFIX + UUID.randomUUID() + ",";
            mBrowserPages.put(url, new BrowserPageEntry(request.url, null, Collections.emptyMap()));
        }
        mNeedsReload = false;
        mHistoryTraversal = null;
        mRestoredBrowserPageMarker = null;
        finishNavigation();
        mPendingUrl = url;
        if (!browserPage && postData == null) mBrowserNavigationTransition = request.transitionType;
        mPageThemeColor.suspend();
        resumeStoppedUrl(url);
        mFileChooser.cancel();
        mPermissionRequests.cancelAll();
        applyDesktopSiteForUrl(view, request.url);
        applyAutoDarkening(view, request.url);
        applyPageContentSettings(view, request.url);
        mExpectedGetNavigation = postData == null && isWebUrl(url) ? url : null;
        if (request.hasOpaqueInitiator) {
            mOpaqueNavigation = request;
            view.loadUrl(createOpaqueDocumentUrl(url, view.getSettings().getJavaScriptEnabled()));
        } else if (postData != null) {
            view.postUrl(url, postData);
        } else if (!headers.isEmpty()) {
            view.loadUrl(url, headers);
        } else {
            view.loadUrl(url);
        }
    }

    private static Map<String, String> validate(NavigationRequest request) {
        Uri url = Uri.parse(request.url);
        String scheme = url.getScheme();
        boolean network = "https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme);
        boolean hasPost = request.hasPostData();
        String headerBlock = request.verbatimHeaders;
        if (request.hasOpaqueInitiator
                && (!network || url.getHost() == null || url.getEncodedUserInfo() != null
                        || hasPost || (headerBlock != null && !headerBlock.isBlank()))) {
            throw new IllegalArgumentException("Unsupported opaque navigation request");
        }
        if (!network
                && (hasPost
                        || (!"about:blank".equals(request.url)
                                && !"data".equalsIgnoreCase(scheme)
                                && !"blob".equalsIgnoreCase(scheme)))) {
            throw new IllegalArgumentException("Unsupported WebView navigation URL");
        }
        if (headerBlock == null || headerBlock.trim().isEmpty()) return Collections.emptyMap();
        if (!network || request.removeExtraHeadersOnCrossOriginRedirect) {
            throw new UnsupportedOperationException(
                    "WebView cannot preserve this request's header policy");
        }

        var headers = new LinkedHashMap<String, String>();
        for (String line : headerBlock.split("\r?\n")) {
            if (line.isEmpty()) continue;
            int separator = line.indexOf(':');
            if (separator <= 0 || line.indexOf('\r') >= 0) {
                throw new IllegalArgumentException("Invalid navigation header");
            }
            String name = line.substring(0, separator).toLowerCase(Locale.ROOT);
            if (!name.matches("[!#$%&'*+.^_`|~0-9a-z-]+")
                    || headers.putIfAbsent(name, line.substring(separator + 1).trim()) != null) {
                throw new IllegalArgumentException("Invalid or duplicate navigation header");
            }
        }
        if (hasPost) {
            if (headers.size() == 1
                    && "application/x-www-form-urlencoded"
                            .equalsIgnoreCase(headers.get("content-type"))) {
                return Collections.emptyMap();
            }
            throw new UnsupportedOperationException("WebView cannot send additional POST headers");
        }
        return headers;
    }

    @Override
    public void setVisibility(PageVisibility visibility) {
        if (mVisibility != visibility) mVisibilityChangedAtMillis = SystemClock.elapsedRealtime();
        mVisibility = visibility;
        if (visibility != PageVisibility.VISIBLE) {
            mCredentialInteraction.invalidate();
            mAutofillInteraction.invalidate();
            cancelPageFullscreen();
        }
        if (visibility != PageVisibility.VISIBLE) cancelHttpAuth();
        if (visibility != PageVisibility.VISIBLE) mJavaScriptDialogs.hideTabDialog();
        if (visibility == PageVisibility.HIDDEN) mFileChooser.cancel();
        if (visibility != PageVisibility.VISIBLE) mPermissionRequests.cancelAll();
        WebView view = mView;
        if (view == null) return;
        if (visibility == PageVisibility.VISIBLE) refreshRenderingPreferences();
        applySurfaceVisibility();
        if (visibility == PageVisibility.HIDDEN) view.onPause();
        else view.onResume();
        WebView offlineView = getOfflineSurface();
        if (offlineView != null) {
            if (visibility == PageVisibility.HIDDEN) offlineView.onPause();
            else offlineView.onResume();
        }
        var reader = mReaderPage;
        if (reader != null) {
            if (visibility == PageVisibility.HIDDEN) reader.mPage.getView().onPause();
            else reader.mPage.getView().onResume();
        }
        if (visibility == PageVisibility.VISIBLE)
            view.post(() -> showDeferredJavaScriptAlert(view));
        updateThemeColorObservation();
    }

    @Override
    public DiscardState getDiscardState() {
        return new DiscardState(mVisibility, mVisibilityChangedAtMillis, mDiscardedState != null);
    }

    private void applySurfaceVisibility() {
        WebView view = mView;
        if (view == null) return;
        boolean isPrinting = mPagePrint != null && mPagePrint.mStarted;
        int visibility =
                mVisibility == PageVisibility.VISIBLE && !isPrinting
                        ? View.VISIBLE
                        : View.INVISIBLE;
        view.setVisibility(visibility);
        WebView offlineView = getOfflineSurface();
        if (offlineView != null) offlineView.setVisibility(visibility);
        var reader = mReaderPage;
        if (reader != null) reader.mPage.getView().setVisibility(visibility);
    }

    @Override
    public boolean usesViewDrivenBrowserControls() {
        return true;
    }

    @Override
    public boolean hasHostWindow() {
        var surface = getSurface();
        return surface != null && (mHasAssignedHost || surface.getParent() != null);
    }

    @Override
    public boolean detachFromHostWindow() {
        WebView view = mView;
        cancelPageFullscreen();
        cancelHttpAuth();
        finishPagePrint();
        mHasAssignedHost = false;
        mJavaScriptDialogs.cancel();
        if (view != null) detachView(view);
        var offlineView = getOfflineSurface();
        if (offlineView != null) detachView(offlineView);
        if (mReaderPage != null) detachView(mReaderPage.mPage.getView());
        mFileChooser.cancel();
        mPermissionRequests.cancelAll();
        Context application = mWindowContext.getApplicationContext();
        if (application != null) mWindowContext = application;
        finishReparenting();
        return view != null;
    }

    @Override
    public void setWindowContext(Context windowContext) {
        mHasAssignedHost = true;
        mWindowContext = windowContext;
        finishReparenting();
    }

    @Override
    public void finishReparenting() {
        WebView view = mView;
        if (view != null) {
            ((MutableContextWrapper) view.getContext()).setBaseContext(mWindowContext);
            refreshRenderingPreferences();
        }
        if (mOfflineError != null) mOfflineError.setWindowContext(mWindowContext);
        if (mOfflineArchive != null) mOfflineArchive.mArchive.setWindowContext(mWindowContext);
        if (mReaderPage != null) mReaderPage.mPage.reparent(mWindowContext);
    }

    @Override
    public boolean dispatchesPageKeyEvents() {
        return true;
    }

    @Override
    public boolean exitPageFullscreen() {
        var fullscreen = mFullscreenPage;
        if (fullscreen == null) return false;
        if (!mFullscreenExitRequested) {
            mFullscreenExitRequested = true;
            fullscreen.callback().onCustomViewHidden();
        }
        return true;
    }

    private void cancelPageFullscreen() {
        var fullscreen = mFullscreenPage;
        if (fullscreen == null) return;
        exitPageFullscreen();
        if (mFullscreenPage == fullscreen) finishPageFullscreen(fullscreen);
    }

    private void finishPageFullscreen(FullscreenPage fullscreen) {
        mFullscreenPage = null;
        mFullscreenExitRequested = false;
        mLoadObserver.onPageFullscreenExited(fullscreen.view());
    }

    @Override
    public @Nullable View getPageFullscreenSurface() {
        return mFullscreenPage == null ? null : mView;
    }

    @Override
    public void clearSelection() {
        if (mView instanceof SessionView view) view.finishTextActionMode();
    }

    @Override
    public @Nullable View getSurface() {
        var reader = mReaderPage;
        if (reader != null && reader.mShown) return reader.mPage.getView();
        WebView offlineView = getOfflineSurface();
        return offlineView == null ? mView : offlineView;
    }

    private @Nullable WebView getReaderSource(String expectedUrl) {
        WebView view = mView;
        return !mClosed
                        && view != null
                        && !mNetworkBlocked
                        && mPendingUrl == null
                        && mLoadingUrl == null
                        && mOfflineError == null
                        && mOfflineArchive == null
                        && mFullscreenPage == null
                        && isWebUrl(expectedUrl)
                        && expectedUrl.equals(view.getUrl())
                        && expectedUrl.equals(getLastCommittedPageUrl())
                        && getMaliciousContentStatus() == ConnectionMaliciousContentStatus.NONE
                ? view
                : null;
    }

    @Override
    public void evaluatePageScript(
            String expectedUrl, String script, Consumer<@Nullable String> onResult) {
        WebView view = getReaderSource(expectedUrl);
        if (view == null || mReaderPage != null) {
            onResult.accept(null);
            return;
        }
        long navigationId = mExternalNavigationChainId;
        view.evaluateJavascript(
                script,
                result ->
                        onResult.accept(
                                navigationId == mExternalNavigationChainId
                                                && getReaderSource(expectedUrl) == view
                                        ? result
                                        : null));
    }

    @Override
    public boolean openReaderPage(
            String sourceUrl,
            String shell,
            String articleScript,
            Consumer<Float> onFontScaleChanged,
            Runnable onShown,
            Runnable onClosed) {
        if (getReaderSource(sourceUrl) == null || mReaderPage != null) return false;
        ReaderPagePresentation reader;
        try {
            reader = new ReaderPagePresentation(
                    sourceUrl, articleScript, onFontScaleChanged, onShown, onClosed);
        } catch (IllegalStateException | IllegalArgumentException | UnsupportedOperationException e) {
            return false;
        }
        mReaderPage = reader;
        reader.mPage.load(shell);
        return true;
    }

    @Override
    public boolean isShowingReaderPage() {
        return mReaderPage != null && mReaderPage.mShown;
    }

    @Override
    public void updateReaderPage(String script) {
        var reader = mReaderPage;
        if (reader != null && reader.mShown) reader.mPage.update(script, result -> {});
    }

    private void closeReaderPage(boolean restoreSurface) {
        var reader = mReaderPage;
        if (reader == null) return;
        mReaderPage = null;
        if (reader.mShown) forgetFindSession();
        detachView(reader.mPage.getView());
        reader.mPage.close();
        if (restoreSurface && reader.mShown) mSurfaceChanged.accept(mView);
        reader.mOnClosed.run();
    }

    private final class ReaderPagePresentation {
        private final String mSourceUrl;
        private final WebViewReaderPage mPage;
        private final Runnable mOnShown;
        private final Runnable mOnClosed;
        private boolean mShown;

        ReaderPagePresentation(
                String sourceUrl, String articleScript, Consumer<Float> onFontScaleChanged,
                Runnable onShown, Runnable onClosed) {
            mSourceUrl = sourceUrl;
            mOnShown = onShown;
            mOnClosed = onClosed;
            mPage = new WebViewReaderPage(
                    mWindowContext,
                    mProfileName,
                    articleScript,
                    url -> {
                        if (mReaderPage == this && mShown) navigate(urlRequest(url));
                    },
                    scale -> {
                        if (mReaderPage == this && mShown) onFontScaleChanged.accept(scale);
                    },
                    this::show,
                    () -> {
                        if (mReaderPage == this) closeReaderPage(true);
                    });
        }

        private void show() {
            if (mReaderPage != this || mShown) return;
            if (getReaderSource(mSourceUrl) == null) {
                closeReaderPage(true);
                return;
            }
            forgetFindSession();
            mShown = true;
            applySurfaceVisibility();
            if (mVisibility == PageVisibility.HIDDEN) mPage.getView().onPause();
            mSurfaceChanged.accept(mPage.getView());
            if (mReaderPage == this) mOnShown.run();
        }
    }

    private @Nullable WebView getOfflineSurface() {
        var archive = mOfflineArchive;
        if (archive != null && archive.mShown) return archive.mArchive.getView();
        return mOfflineError == null ? null : mOfflineError.getView();
    }

    @Override
    public boolean hasPage() {
        return mView != null;
    }

    @Override
    public boolean supportsAudioMuting() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO);
    }

    @Override
    public boolean isAudioMuted() {
        return mView != null && supportsAudioMuting() && WebViewCompat.isAudioMuted(mView);
    }

    @Override
    public void setBrowserPageAudioMuted(boolean muted) {
        mBrowserPageAudioMuted = muted;
        refreshPageAudio();
    }

    @Override
    public void setSiteAudioMuted(String url, boolean muted) {
        if (!mClosed && supportsAudioMuting()) {
            mSitePermissions.setSoundMuted(url, muted, mPrivateProfile != null);
        }
    }

    private void refreshPageAudio() {
        WebView view = mView;
        if (view == null || !supportsAudioMuting()) return;
        boolean muted = isSoundBlocked(mPendingUrl) || isSoundBlocked(mSoundCommittedUrl);
        if (mSoundCommittedUrl != null
                && (mSoundCommittedUrl.startsWith("chrome:")
                        || mSoundCommittedUrl.startsWith("chrome-native:"))) {
            muted |= mBrowserPageAudioMuted;
        }
        if (WebViewCompat.isAudioMuted(view) != muted) WebViewCompat.setAudioMuted(view, muted);
    }

    private boolean isSoundBlocked(@Nullable String url) {
        return url != null
                && WebViewPermissionRequests.httpOrigin(url, true) != null
                && mSitePermissions.isSoundBlocked(url);
    }

    @Override
    public boolean canPrintPage() {
        WebView view = mView;
        return !mClosed
                && view != null
                && mVisibility == PageVisibility.VISIBLE
                && view.isAttachedToWindow()
                && mPagePrint == null
                && !mThemeDocumentError
                && mPendingUrl == null
                && mLoadingUrl == null
                && mHistoryTraversal == null
                && mStoppedLoadUrl == null
                && getLastCommittedPageUrl() != null;
    }

    @Override
    public boolean printPage(String documentName, Predicate<PrintDocumentAdapter> submit) {
        WebView view = mView;
        if (view == null || !canPrintPage()) return false;
        var print = new PagePrint(view, documentName);
        mPagePrint = print;
        boolean submitted = false;
        try {
            submitted = submit.test(print);
            return submitted;
        } finally {
            if (!submitted) print.onFinish();
        }
    }

    private void finishPagePrint() {
        var print = mPagePrint;
        if (print != null) print.onFinish();
    }

    private void cancelHttpAuth() {
        var pending = mHttpAuth;
        if (pending != null) pending.cancel();
    }

    @Override
    public boolean supportsAutoDarkening() {
        return !mClosed
                && mView != null
                && WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING);
    }

    @Override
    public void refreshRenderingPreferences() {
        WebView view = mView;
        if (mClosed) return;
        for (var prepared : mPreparedViews) {
            if (prepared != view) applyPageContentSettings(prepared, prepared.getUrl());
        }
        if (view == null) return;
        String url = mPendingUrl != null ? mPendingUrl : mLoadingUrl;
        if (url == null && mHistoryTraversal != null) url = mHistoryTraversal.url();
        String currentUrl = url == null ? getCurrentHistoryUrl() : url;
        applyAutoDarkening(view, currentUrl);
        applyPageContentSettings(view, currentUrl);
    }

    @SuppressWarnings("SetJavaScriptEnabled")
    private void applyPageContentSettings(WebView view, @Nullable String url) {
        String currentUrl = url == null ? "" : visibleUrl(url);
        var settings = view.getSettings();
        boolean enableJavaScript = mJavaScriptPolicy.test(currentUrl);
        boolean allowPopups = mPopupPolicy.test(currentUrl);
        boolean acceptThirdPartyCookies = mThirdPartyCookiePolicy.test(currentUrl);
        var cookies = CookieManager.getInstance();
        if (cookies.acceptThirdPartyCookies(view) != acceptThirdPartyCookies) {
            cookies.setAcceptThirdPartyCookies(view, acceptThirdPartyCookies);
        }
        if (settings.getJavaScriptEnabled() != enableJavaScript) {
            settings.setJavaScriptEnabled(enableJavaScript);
        }
        if (settings.getJavaScriptCanOpenWindowsAutomatically() != allowPopups) {
            settings.setJavaScriptCanOpenWindowsAutomatically(allowPopups);
        }
    }

    private void applyAutoDarkening(WebView view, @Nullable String url) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) return;
        var settings = view.getSettings();
        boolean enabled = mAutoDarkeningPolicy.test(url == null ? "" : visibleUrl(url));
        if (WebSettingsCompat.isAlgorithmicDarkeningAllowed(settings) != enabled) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, enabled);
        }
    }

    private static WebViewDesktopSite desktopSite(WebView view) {
        return ((SessionView) view).mDesktopSite;
    }

    private void applyDesktopSiteForUrl(WebView view, @Nullable String url) {
        WebViewDesktopSite desktopSite = desktopSite(view);
        desktopSite.setEnabled(desktopSiteForUrl(url));
        if (view == mView) mUseDesktopSite = desktopSite.isEnabled();
    }

    private boolean desktopSiteForUrl(@Nullable String url) {
        return (url != null && mDesktopSitePolicy != null && isWebUrl(url))
                ? mDesktopSitePolicy.test(url)
                : mUseDesktopSite;
    }

    private static boolean isWebUrl(String url) {
        String scheme = Uri.parse(url).getScheme();
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
    }

    private void deferNavigationWithSiteUserAgent(WebView view, String url) {
        Object token = new Object();
        mDeferredUserAgentNavigation = token;
        mUiHandler.post(
                () -> {
                    if (!mClosed && view == mView && mDeferredUserAgentNavigation == token) {
                        navigate(urlRequest(url));
                    }
                });
    }

    @Override
    public boolean supportsDesktopSite() {
        WebView view = mView;
        return !mClosed && view != null && desktopSite(view).isSupported();
    }

    @Override
    public boolean isUsingDesktopUserAgent() {
        return mUseDesktopSite;
    }

    @Override
    public void setUseDesktopUserAgent(boolean desktop, boolean reloadOnChange) {
        if (mClosed) return;
        WebView view = mView;
        if (view == null) {
            mUseDesktopSite = desktop;
            return;
        }
        WebViewDesktopSite desktopSite = desktopSite(view);
        boolean changed = desktopSite.setEnabled(desktop);
        mUseDesktopSite = desktopSite.isEnabled();
        if (changed
                && reloadOnChange
                && mPendingUrl == null
                && mLoadingUrl == null
                && getCurrentHistoryUrl() != null) {
            reloadUsingCurrentUserAgent(view, false);
        }
    }

    @Override
    public boolean supportsFindInPage() {
        return !mClosed && hasPage();
    }

    @Override
    public @Nullable FindSession openFindSession() {
        var reader = mReaderPage;
        var archive = mOfflineArchive;
        WebView view = archive != null && archive.mShown ? archive.mArchive.getView() : mView;
        if (reader != null && reader.mShown) view = reader.mPage.getView();
        if (mClosed || view == null) return null;
        String previousText = "";
        if (mFindSession != null) {
            mFindSession.destroy();
            previousText = mFindSession.getPreviousFindText();
        }
        mFindSession =
                new WebViewFindSession(view, previousText, mLoadObserver::onFindResultAvailable);
        return mFindSession;
    }

    @Override
    public @Nullable String getPageTitle() {
        var offline = getActiveOfflineDocument();
        if (offline != null) return offline.title();
        return mView == null ? null : mView.getTitle();
    }

    @Override
    public @Nullable OfflineArchiveView createOfflineArchiveView(
            Context context, Uri uri, Consumer<String> openLink, Runnable onLoadFailed) {
        if (mClosed || mPrivateProfile != null) return null;
        return new WebViewOfflineArchive(context, uri, openLink, onLoadFailed);
    }

    @Override
    public @Nullable OfflineErrorView showOfflineError(
            String failedUrl,
            String html,
            int highScore,
            BiConsumer<OfflineErrorView, OfflineErrorView.Action> onAction,
            IntConsumer onHighScoreChanged,
            Runnable onReady) {
        if (mClosed
                || mView == null
                || mVisibility != PageVisibility.VISIBLE
                || !failedUrl.equals(mOfflineFailureUrl)
                || html.isEmpty()
                || !WebViewOfflineError.isSupported()) {
            return null;
        }
        closeOfflineError(false);
        var page = new WebViewOfflineError(
                mWindowContext,
                highScore,
                onAction,
                onHighScoreChanged,
                onReady,
                () -> reload(false),
                url -> navigate(urlRequest(url)),
                () -> closeOfflineError(true));
        mOfflineError = page;
        mSurfaceChanged.accept(page.getView());
        if (mOfflineError != page) return null;
        page.load(html);
        return page;
    }

    private void closeOfflineError(boolean restoreSurface) {
        var page = mOfflineError;
        if (page == null) return;
        mOfflineError = null;
        detachView(page.getView());
        page.close();
        if (restoreSurface) mSurfaceChanged.accept(mView);
    }

    @Override
    public boolean isCurrentOfflineFailure(String url, long failureId) {
        return !mClosed && mView != null && mOfflineFailureId == failureId
                && url.equals(mOfflineFailureUrl);
    }

    @Override
    public boolean showOfflineFallback(
            OfflineDocument document, long failureId, Runnable onLoadFailed) {
        if (mPrivateProfile != null || !isCurrentOfflineFailure(document.url(), failureId)) {
            return false;
        }
        closeOfflineArchive(true);
        var presentation = new OfflineArchivePresentation(document, onLoadFailed);
        mOfflineArchive = presentation;
        presentation.mArchive.reload();
        return true;
    }

    @Override
    public @Nullable OfflineDocument getActiveOfflineDocument() {
        var archive = mOfflineArchive;
        return archive != null && archive.mShown ? archive.mDocument : null;
    }

    private void resetPagePresentation(boolean restoreSurface) {
        closeReaderPage(restoreSurface);
        mOfflineFailureUrl = null;
        boolean wasShowing = getOfflineSurface() != null;
        closeOfflineArchive(false);
        closeOfflineError(false);
        if (restoreSurface && wasShowing) mSurfaceChanged.accept(mView);
    }

    private void closeOfflineArchive(boolean restoreSurface) {
        var archive = mOfflineArchive;
        if (archive == null) return;
        mOfflineArchive = null;
        if (archive.mShown) forgetFindSession();
        detachView(archive.mArchive.getView());
        archive.mArchive.close();
        if (archive.mShown && restoreSurface) mSurfaceChanged.accept(mView);
    }

    private final class OfflineArchivePresentation {
        private final OfflineDocument mDocument;
        private final WebViewOfflineArchive mArchive;
        private boolean mShown;

        OfflineArchivePresentation(OfflineDocument document, Runnable onLoadFailed) {
            mDocument = document;
            mArchive = new WebViewOfflineArchive(
                    mWindowContext,
                    document.playbackUri(),
                    url -> navigate(urlRequest(url)),
                    this::show,
                    () -> {
                        if (mOfflineArchive != this) return;
                        closeOfflineArchive(true);
                        onLoadFailed.run();
                    });
        }

        private void show() {
            if (mOfflineArchive != this || mShown) return;
            closeOfflineError(false);
            forgetFindSession();
            mShown = true;
            applySurfaceVisibility();
            if (mVisibility == PageVisibility.HIDDEN) mArchive.getView().onPause();
            mSurfaceChanged.accept(mArchive.getView());
            if (mOfflineArchive == this) mLoadObserver.onOfflineArchiveShown(mDocument.url());
        }
    }

    @Override
    public @Nullable String getUserAgentForExplicitDownload() {
        if (mClosed
                || mView == null
                || mNetworkBlocked
                || getMaliciousContentStatus() != ConnectionMaliciousContentStatus.NONE) {
            return null;
        }
        return mView.getSettings().getUserAgentString();
    }

    @Override
    public PageDownloadRequest.@Nullable RequestCookies getCookiesForExplicitDownload(String url) {
        WebView view = mView;
        if (view == null || getUserAgentForExplicitDownload() == null || !isWebUrl(url)) return null;
        try {
            var manager = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
                    ? WebViewCompat.getProfile(view).getCookieManager() : CookieManager.getInstance();
            String cookie = manager.getCookie(url);
            if (cookie == null || cookie.isEmpty()) return new PageDownloadRequest.RequestCookies("");
            String page = getLastCommittedPageUrl();
            if (page == null || !sameSecureOrigin(Uri.parse(page), Uri.parse(url))) return null;
            return new PageDownloadRequest.RequestCookies(cookie);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private static boolean sameSecureOrigin(Uri first, Uri second) {
        String host = first.getHost();
        int firstPort = first.getPort() == -1 ? 443 : first.getPort();
        int secondPort = second.getPort() == -1 ? 443 : second.getPort();
        return "https".equals(first.getScheme()) && "https".equals(second.getScheme())
                && host != null && host.equalsIgnoreCase(second.getHost()) && firstPort == secondPort;
    }

    @Override
    public boolean canSaveOfflinePage() {
        var view = mView;
        String url = view == null ? null : view.getUrl();
        return !mClosed
                && mOfflineFailureUrl == null
                && !mNetworkBlocked
                && mPrivateProfile == null
                && mPendingUrl == null
                && mLoadingUrl == null
                && url != null
                && isWebUrl(url)
                && !mBrowserPageResolver.test(url)
                && getMaliciousContentStatus() == ConnectionMaliciousContentStatus.NONE;
    }

    @Override
    public boolean canSaveRecentOfflinePage() {
        return mRecentSnapshotUrl != null && canSaveOfflinePage()
                && mRecentSnapshotUrl.equals(getLastCommittedPageUrl());
    }

    private void resetCaptureNavigation() {
        mExpectedGetNavigation = null;
        mRecentSnapshotUrl = null;
        mCaptureVersion++;
    }

    @Override
    public void saveOfflinePage(File archive, String expectedUrl, Consumer<Boolean> onComplete) {
        var view = mView;
        if (view == null || !canSaveOfflinePage() || !expectedUrl.equals(view.getUrl())) {
            onComplete.accept(false);
            return;
        }

        long version = mCaptureVersion;
        Consumer<Boolean> done = saved -> onComplete.accept(saved && view == mView
                && version == mCaptureVersion && canSaveOfflinePage() && expectedUrl.equals(view.getUrl()));
        if (!view.getSettings().getJavaScriptEnabled()) {
            saveNativeArchive(view,archive,done);
            return;
        }
        evaluatePageScript(expectedUrl, "!!document.querySelector('canvas,input[value],textarea,select')",
                sensitive -> {
                    if (view != mView || version != mCaptureVersion || sensitive == null) {
                        done.accept(false);
                    } else if ("false".equals(sensitive)) {
                        saveNativeArchive(view,archive,done);
                    } else {
                        PluginDocument.readDocument(this,expectedUrl,PluginDocument.SNAPSHOT,
                                PluginDocument.LIMIT,html -> {
                                    if (html == null) done.accept(false);
                                    else PluginDocument.save(archive,expectedUrl,html,mUiHandler,done);
                                });
                    }
                });
    }

    private static void saveNativeArchive(WebView view, File archive, Consumer<Boolean> done) {
        try {
            view.saveWebArchive(
                    archive.getAbsolutePath(),
                    false,
                    saved -> done.accept(archive.getAbsolutePath().equals(saved)));
        } catch (RuntimeException failure) {
            done.accept(false);
        }
    }

    @Override
    public @Nullable Bitmap getPageFavicon() {
        return mView == null ? null : mView.getFavicon();
    }

    @Override
    public @ConnectionSecurityLevel int getSecurityLevel() {
        return mPageSecurity.getSecurityLevel(mView);
    }

    @Override
    public @ConnectionMaliciousContentStatus int getMaliciousContentStatus() {
        return mPageSecurity.getMaliciousContentStatus(mView);
    }

    @Override
    public boolean isHttpsOnlyModeUpgraded() {
        return false;
    }

    @Override
    public byte @Nullable [][] getPageCertificateChain() {
        return mPageSecurity.getCertificateChain(mView);
    }

    @Override
    public @Nullable PagePermissionSettings getPagePermissionSettings() {
        String origin = getSitePermissionOrigin(mView);
        if (origin != null) {
            return mSitePermissions.getSettings(
                    mPermissionRequests, origin, mProtectedMediaIdentifierPolicy.getAsBoolean());
        }
        origin = getSoundSettingsOrigin();
        if (origin == null) return null;
        var setting = mSitePermissions.getDecision(origin, origin, PagePermissionRequest.Kind.SOUND);
        return setting == null ? null : new PagePermissionSettings(
                origin, Map.of(PagePermissionRequest.Kind.SOUND, setting));
    }

    @Override
    public boolean resetPagePermissionSettings(String origin) {
        if (!origin.equals(getSitePermissionOrigin(mView)) && !origin.equals(getSoundSettingsOrigin())) {
            return false;
        }
        mPermissionRequests.cancelAll();
        mSitePermissions.reset(origin);
        return true;
    }

    private @Nullable String getSoundSettingsOrigin() {
        String url = mSoundCommittedUrl;
        return mView == null || url == null ? null : WebViewPermissionRequests.httpOrigin(url, true);
    }

    @Override
    public boolean revokePageOneTimePermission(String origin, PagePermissionRequest.Kind kind) {
        return origin.equals(getSitePermissionOrigin(mView))
                && mSitePermissions.revokeOneTimeGrant(mPermissionRequests, origin, kind);
    }

    @Override
    public void setProtectedMediaIdentifierPolicy(BooleanSupplier policy) {
        mProtectedMediaIdentifierPolicy = policy;
        mPermissionRequests.setProtectedMediaIdentifierPolicy(policy);
    }

    @Override
    public @Nullable Bitmap captureThumbnail(float scale) {
        View view = getSurface();
        if (view == null
                || mVisibility != PageVisibility.VISIBLE
                || !view.isAttachedToWindow()
                || !view.isShown()
                || (mOfflineError == null && getCurrentBrowserPageMarker() != null)
                || !(scale > 0 && scale <= 1)) {
            return null;
        }
        int width = Math.round(view.getWidth() * scale);
        int height = Math.round(view.getHeight() * scale);
        if (width <= 0 || height <= 0) return null;
        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError failure) {
            return null;
        }
        Canvas canvas = new Canvas(bitmap);
        canvas.scale(scale, scale);
        canvas.translate(-view.getScrollX(), -view.getScrollY());
        view.draw(canvas);
        return bitmap;
    }

    @Override
    public @Nullable SavedPageState capturePageState(
            @Nullable DeferredNavigation pendingNavigation) {
        NavigationRequest pending = pendingRequest(pendingNavigation);
        WebView view = mView;
        if (view == null && mDiscardedState != null) {
            return pending == null ? mDiscardedState : mDiscardedState.withPending(pending, null);
        }
        String provider = providerPackageName();
        if (provider == null) return null;
        Bundle historyBundle = new Bundle();
        WebBackForwardList history = view == null ? null : view.saveState(historyBundle);
        var entry = history == null ? null : history.getCurrentItem();
        String rawUrl = entry == null ? (view == null ? null : view.getUrl()) : entry.getUrl();
        if (isOpaqueDocument(rawUrl) || (rawUrl == null && mOpaqueNavigation != null)) {
            return WebViewPageStateCodec.capture(
                    provider,
                    mProfileName,
                    null,
                    null,
                    new Bundle(),
                    pending == null ? mOpaqueNavigation : pending,
                    Collections.emptyMap());
        }
        String url = rawUrl == null ? null : visibleUrl(rawUrl);
        if (view != null && mPrivateProfile == null && url != null) {
            var historySnapshot = getNavigationHistory();
            if (historySnapshot != null && historySnapshot.currentIndex() >= 0
                    && historySnapshot.currentIndex() < historySnapshot.urls().size()
                    && url.equals(historySnapshot.urls().get(historySnapshot.currentIndex()))) {
                PortableHistory.write(historyBundle,historySnapshot,view.getScrollY(),mImportedHistory,
                        view.getResources().getDisplayMetrics().density);
            }
        }
        String title = entry == null ? (view == null ? null : view.getTitle()) : entry.getTitle();
        BrowserPageEntry browserPage = rawUrl == null ? null : mBrowserPages.get(rawUrl);
        if (browserPage != null && browserPage.title() != null) {
            title = browserPage.title();
        }
        return WebViewPageStateCodec.capture(
                provider,
                mProfileName,
                url,
                title,
                historyBundle,
                pending,
                history == null
                        ? Collections.emptyMap()
                        : getBrowserPagesInHistory(history, mBrowserPages),
                view != null && url != null && isWebUrl(url) && url.equals(view.getUrl())
                                && mPendingUrl == null && mOfflineFailureUrl == null
                        ? view.getScrollY()
                        : 0);
    }

    @Override
    public @Nullable SavedPageState createUrlRestoreState(String url) {
        String provider = providerPackageName();
        if (provider == null) return null;
        return WebViewPageStateCodec.capture(
                provider, mProfileName, url, null, new Bundle(), null, Collections.emptyMap());
    }

    @Override
    public @Nullable SavedPageState appendPendingNavigation(
            SavedPageState state, DeferredNavigation navigation, @Nullable String title) {
        NavigationRequest request = pendingRequest(navigation);
        if (!(state instanceof PageState pageState) || request == null) return null;
        return pageState.withPending(request, title);
    }

    @Override
    public void loadPendingNavigation(DeferredNavigation navigation) {
        NavigationRequest request = pendingRequest(navigation);
        if (request != null) navigate(request);
    }

    private static @Nullable NavigationRequest pendingRequest(
            @Nullable DeferredNavigation navigation) {
        if (navigation == null) return null;
        if (!(navigation instanceof WebViewDeferredNavigation deferred)) {
            throw new IllegalArgumentException("Expected WebView deferred navigation");
        }
        return deferred.discarded ? null : deferred.request;
    }

    @Override
    public int getPageThemeColorForPersistence() {
        return mPageThemeColor.getColor();
    }

    @Override
    public @Nullable PageHistory getNavigationHistory() {
        WebView view = mView;
        if (view == null) return mDiscardedHistory;
        if (mImportedHistory != null) return mImportedHistory.snapshot();
        WebBackForwardList history = view.copyBackForwardList();
        var current = history.getCurrentItem();
        if (current != null && isOpaqueDocument(current.getUrl())) return null;
        var urls = new ArrayList<String>(history.getSize());
        for (int i = 0; i < history.getSize(); i++) {
            urls.add(visibleUrl(history.getItemAtIndex(i).getUrl()));
        }
        return new PageHistory(history.getCurrentIndex(), urls);
    }

    @Override
    public @Nullable String getPreviousNavigationUrl() {
        PageHistory history = getNavigationHistory();
        return history == null || history.currentIndex() <= 0
                ? null
                : history.urls().get(history.currentIndex() - 1);
    }

    @Override
    public void copyNavigationHistoryFrom(PageSession source) {
        if (source == this || (!(source instanceof WebViewPageSession) && !(source instanceof PluginPageSession))) return;
        SavedPageState state = source.capturePageState(null);
        PreparedPage copy =
                state == null
                        ? null
                        : prepareRestoredPage(state, mVisibility == PageVisibility.HIDDEN, false);
        if (copy != null) copy.attach();
    }

    @Override
    public boolean hasPendingNonNtpNavigation() {
        String url = mPendingUrl;
        if (url == null || "about:blank".equals(url)) return false;
        String browserUrl = browserPageUrl(url);
        return browserUrl == null || !mIsNewTabPage.test(browserUrl);
    }

    @Override
    public void goToNavigationIndex(int index) {
        WebView view = mView;
        if (view == null) return;
        var imported = mImportedHistory;
        if (imported != null && view instanceof SessionView session) {
            if (!imported.canMove(index)) return;
            float density = view.getResources().getDisplayMetrics().density;
            String url = imported.select(index,Math.round(view.getScrollY() / density));
            if (!canNavigate(urlRequest(url))) {
                imported.cancel();
                return;
            }
            int nativeEntry = imported.nativeEntry(index);
            var nativeHistory = view.copyBackForwardList();
            if (nativeEntry >= 0 && nativeEntry < nativeHistory.getSize()
                    && nativeEntry != nativeHistory.getCurrentIndex()
                    && url.equals(visibleUrl(nativeHistory.getItemAtIndex(nativeEntry).getUrl()))) {
                traverseHistory(view,nativeHistory,nativeEntry);
                return;
            }
            session.mReadingUrl = url;
            session.mReadingOffset = Math.round(imported.offset(index) * density);
            session.mReadingDeadline = 0;
            navigate(urlRequest(url));
            return;
        }
        WebBackForwardList history = view.copyBackForwardList();
        if (index >= 0 && index < history.getSize() && index != history.getCurrentIndex()) {
            traverseHistory(view, history, index);
        }
    }

    @Override
    public @Nullable PageUnloadRequest getBeforeUnloadRequest() {
        return null;
    }

    @Override
    public boolean needsReload() {
        return mNeedsReload;
    }

    @Override
    public void markNeedsReload() {
        mNeedsReload = true;
    }

    @Override
    public void loadIfNecessary() {
        if (!mNeedsReload) return;
        mNeedsReload = false;
        PageState state = mDiscardedState;
        if (state == null) {
            reload(false);
            return;
        }
        boolean hidden = mVisibility == PageVisibility.HIDDEN;
        PreparedPage restored = prepareRestoredPage(state, hidden, false);
        if (restored != null) {
            restored.attach();
        } else {
            String fallback = state.getFallbackUrlForRestorationFailure();
            if (fallback != null) {
                prepareNewPage(hidden, false).attach();
                loadRestoreFallback(fallback);
            }
        }
    }

    @Override
    public void discard(Runnable onDiscarded) {
        if (mView == null) return;
        var state = (PageState) capturePageState(null);
        mDiscardedHistory = getNavigationHistory();
        mDiscardedState = state;
        mNeedsReload = state != null;
        releaseActiveView();
        onDiscarded.run();
    }

    @Override
    public void reload(boolean bypassCache) {
        WebView view = mView;
        if (view == null) return;
        String failedUrl = mOfflineFailureUrl;
        if (failedUrl != null && !failedUrl.equals(view.getUrl())) {
            navigate(urlRequest(failedUrl));
            return;
        }
        resetPagePresentation(true);
        if (view != mView) return;
        applyDesktopSiteForUrl(view, getCurrentHistoryUrl());
        applyPageContentSettings(view, getCurrentHistoryUrl());
        reloadUsingCurrentUserAgent(
                view, bypassCache || WebViewSiteVideo.refreshPlayer(view.getUrl()));
    }

    private void reloadUsingCurrentUserAgent(WebView view, boolean bypassCache) {
        resetPagePresentation(true);
        if (view != mView) return;
        String knownGet = mRecentSnapshotUrl;
        resetCaptureNavigation();
        mExpectedGetNavigation = view.getUrl() != null && view.getUrl().equals(knownGet)
                ? knownGet : null;
        cancelHttpAuth();
        finishPagePrint();
        mDeferredUserAgentNavigation = null;
        mJavaScriptDialogs.cancel();
        mHistoryTraversal = null;
        mRestoredBrowserPageMarker = null;
        finishNavigation();
        mReloading = true;
        mPendingUrl = view.getUrl();
        mPageThemeColor.suspend();
        applyAutoDarkening(view, mPendingUrl);
        resumeStoppedUrl(mPendingUrl);
        mFileChooser.cancel();
        mPermissionRequests.cancelAll();
        if (bypassCache) {
            mCacheModeBeforeReload = view.getSettings().getCacheMode();
            view.getSettings().setCacheMode(WebSettings.LOAD_NO_CACHE);
        }
        view.reload();
    }

    @Override
    public void stopLoading() {
        cancelHttpAuth();
        mDeferredUserAgentNavigation = null;
        mExpectedGetNavigation = null;
        boolean wasLoading = mLoadingUrl != null;
        String stoppedUrl = wasLoading ? mLoadingUrl : mPendingUrl;
        mJavaScriptDialogs.cancel();
        if (stoppedUrl != null) mStoppedLoadUrl = stoppedUrl;
        mLoadingUrl = null;
        if (mView != null) mView.stopLoading();
        finishNavigation();
        mHistoryTraversal = null;
        mLegacyFailedUrl = null;
        finishUncommittedNavigation(true);
        refreshRenderingPreferences();
        updateThemeColorObservation();
        if (wasLoading) mLoadObserver.onLoadStopped();
    }

    @Override
    public float getLoadProgress() {
        return mView == null ? 0f : mView.getProgress() / 100f;
    }

    @Override
    public boolean canGoBack() {
        return isShowingReaderPage() || (mView != null && (mImportedHistory != null
                ? mImportedHistory.canMove(mImportedHistory.index() - 1) : mView.canGoBack()));
    }

    @Override
    public boolean canGoForward() {
        return !isShowingReaderPage() && mView != null && (mImportedHistory != null
                ? mImportedHistory.canMove(mImportedHistory.index() + 1) : mView.canGoForward());
    }

    @Override
    public void goBack() {
        if (isShowingReaderPage()) {
            closeReaderPage(true);
            return;
        }
        traverseHistory(-1);
    }

    @Override
    public void goForward() {
        traverseHistory(1);
    }

    private void traverseHistory(int offset) {
        if (mImportedHistory != null) {
            goToNavigationIndex(mImportedHistory.index() + offset);
            return;
        }
        WebView view = mView;
        if (view == null) return;
        WebBackForwardList history = view.copyBackForwardList();
        int index = history.getCurrentIndex() + offset;
        if (index >= 0 && index < history.getSize()) traverseHistory(view, history, index);
    }

    private void traverseHistory(WebView view, WebBackForwardList history, int index) {
        resetPagePresentation(true);
        if (view != mView) return;
        resetCaptureNavigation();
        cancelHttpAuth();
        finishPagePrint();
        mDeferredUserAgentNavigation = null;
        mJavaScriptDialogs.cancel();
        mReloading = false;
        int offset = index - history.getCurrentIndex();
        mHistoryTraversal = new HistoryTraversal(history.getItemAtIndex(index).getUrl(), offset);
        mPageThemeColor.suspend();
        mRestoredBrowserPageMarker = null;
        resumeStoppedUrl(mHistoryTraversal.url());
        applyDesktopSiteForUrl(view, mHistoryTraversal.url());
        applyAutoDarkening(view, mHistoryTraversal.url());
        applyPageContentSettings(view, mHistoryTraversal.url());
        mFileChooser.cancel();
        mPermissionRequests.cancelAll();
        view.goBackOrForward(offset);
    }

    private void resumeStoppedUrl(@Nullable String url) {
        if (url != null && url.equals(mStoppedLoadUrl)) mStoppedLoadUrl = null;
    }

    private void releaseActiveView() {
        mCredentialInteraction.invalidate();
        mAutofillInteraction.invalidate();
        WebView view = mView;
        if (view == null) return;
        cancelPageFullscreen();
        resetPagePresentation(false);
        resetCaptureNavigation();
        cancelHttpAuth();
        finishPagePrint();
        mJavaScriptDialogs.cancel();
        forgetFindSession();
        finishNavigation();
        boolean wasLoading = mLoadingUrl != null;
        mLoadingUrl = null;
        mStoppedLoadUrl = null;
        mLegacyNavigation = null;
        mLegacyFailedUrl = null;
        mHistoryTraversal = null;
        mView = null;
        if (mTabInteractions != null) mTabInteractions.reset();
        if (mDiscardedState != null || mClosed) mPageThemeColor.suspend();
        else mPageThemeColor.clear();
        mFileChooser.cancel();
        mPermissionRequests.cancelAll();
        mPageSecurity.reset();
        destroyView(view);
        mSurfaceChanged.accept(null);
        notifySecurityStateChanged();
        if (wasLoading && mLoadingUrl == null) mLoadObserver.onLoadStopped();
    }

    private void forgetFindSession() {
        if (mFindSession == null) return;
        mFindSession.abandon();
        mFindSession = null;
    }

    private static void detachView(WebView view) {
        if (view.getParent() instanceof ViewGroup parent) parent.removeView(view);
    }

    private static void destroyView(WebView view) {
        detachView(view);
        view.destroy();
    }

    private void destroyPreparedView(WebView view) {
        if (mPreparedViews.remove(view)) destroyView(view);
    }

    @Override
    public void close() {
        if (mClosed) return;
        mClosed = true;
        mSitePermissions.removeSoundObserver(mSoundSettingsChanged);
        mDiscardedState = null;
        mDiscardedHistory = null;
        mNeedsReload = false;
        try {
            for (WebView view : new ArrayList<>(mPreparedViews)) destroyPreparedView(view);
            releaseActiveView();
        } finally {
            if (mPrivateProfile != null) mPrivateProfile.release();
        }
    }
}

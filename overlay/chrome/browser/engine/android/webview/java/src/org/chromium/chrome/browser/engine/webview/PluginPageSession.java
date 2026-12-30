package org.chromium.chrome.browser.engine.webview;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.view.SurfaceControlViewHost;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.chromium.ui.modaldialog.ModalDialogManager;
import org.chromium.ui.modaldialog.ModalDialogManagerHolder;
import org.chromium.ui.modelutil.PropertyModel;

import org.chromium.chrome.browser.engine.DeferredNavigation;
import org.chromium.chrome.browser.engine.PageAutofillDelegate;
import org.chromium.chrome.browser.engine.PageCredentialDelegate;
import org.chromium.chrome.browser.engine.PageDownloadRequest;
import org.chromium.chrome.browser.engine.PageFileChooserRequest;
import org.chromium.chrome.browser.engine.PageJavaScriptDialogRequest;
import org.chromium.chrome.browser.engine.PagePermissionRequest;
import org.chromium.chrome.browser.engine.PagePermissionSettings;
import org.chromium.chrome.browser.engine.NavigationRequest;
import org.chromium.chrome.browser.engine.OfflineArchiveView;
import org.chromium.chrome.browser.engine.PageHistory;
import org.chromium.chrome.browser.engine.PageLinkContextMenu;
import org.chromium.chrome.browser.engine.PageLoadObserver;
import org.chromium.chrome.browser.engine.PageExternalNavigation;
import org.chromium.chrome.browser.engine.PageHttpAuthRequest;
import org.chromium.chrome.browser.engine.PageSession;
import org.chromium.chrome.browser.engine.PageSessionFactory;
import org.chromium.chrome.browser.engine.PageUnloadRequest;
import org.chromium.chrome.browser.engine.PreparedPage;
import org.chromium.chrome.browser.engine.PrimaryPageNavigation;
import org.chromium.chrome.browser.engine.SavedPageState;
import org.chromium.components.find_in_page.FindNotificationDetails;
import org.chromium.components.find_in_page.FindSession;
import org.chromium.components.security_state.ConnectionMaliciousContentStatus;
import org.chromium.components.security_state.ConnectionSecurityLevel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

final class PluginPageSession implements PageSession, ServiceConnection, SurfaceHolder.Callback {
    private static final Map<Integer, PluginPageSession> sServoPages = new HashMap<>();
    private final String mEngine;
    private final EngineRegistry.Capabilities mCapabilities;
    private final String mProfile;
    private final boolean mPrivate;
    private final Runnable mReleased;
    private final Runnable mReaderProfileUsed;
    private final PageSessionFactory mChildren;
    private final boolean mDefaultDesktop;
    private final int mZoomPercent;
    private final long mSuspendDelay;
    private Predicate<String> mPopups = url -> false;
    private Predicate<PageExternalNavigation> mExternal = request -> false;
    private long mExternalChain;
    private long mLastTouch = -1;

    @Override public void setExternalNavigationInterceptor(Predicate<PageExternalNavigation> interceptor) {
        mExternal = interceptor;
    }

    private void external(String url) {
        if (!interactive() || mPending != null || url.length() > 8192 || mLastTouch < 0
                || android.os.SystemClock.elapsedRealtime() - mLastTouch > 5000) return;
        String scheme = Uri.parse(url).normalizeScheme().getScheme();
        if (scheme == null || !java.util.Set.of("tel","mailto","sms","smsto","geo","market","intent").contains(scheme))
            return;
        mLastTouch = -1;
        boolean unused = mExternal.test(new PageExternalNavigation(url,++mExternalChain,false,true,null));
    }
    private final boolean mScriptSupport;
    private final Context mApp;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private Messenger mClient;
    private int mGeneration;
    private long mLastCrash;
    private long mHiddenSince;
    private boolean mSubmitted;
    private boolean mNetworkBlocked;
    private boolean mSafeBrowsing = true;
    private Predicate<String> mThirdPartyCookies = url -> false;
    private int mThreat = ConnectionMaliciousContentStatus.NONE;
    private boolean mCertificateError;
    private boolean mTouched;
    private boolean mEditedPreviously;
    private int mMaxScroll;
    private PageVisibility mVisibility = PageVisibility.VISIBLE;
    private long mVisibilityTime = android.os.SystemClock.elapsedRealtime();
    private final InteractionTracker mTracker = new InteractionTracker() {
        @Override public boolean hadUserInteraction() { return mTouched; }
        @Override public boolean hadFormInteractionInCurrentPage() { return mEditing; }
        @Override public boolean hadFormInteractionInSession() { return mEditedPreviously || mEditing; }
        @Override public void reset() {
            mTouched = false;
            mEditedPreviously = false;
            mEditing = false;
        }
    };
    private boolean mEditing;
    private int mTransfers;
    private boolean mBusyFiles;
    private boolean mMediaPlaying;
    private boolean mSuspended;
    private boolean mStoragePaused;
    private boolean mStorageReleased;
    private int mRetiringAttempts;
    private long mStorageGeneration;
    private int mThemeColor;
    private int mRestoreToken;
    private final Map<Integer,Integer> mOffsets = new HashMap<>();
    private final Runnable mSample = this::samplePosition;
    private final Runnable mSuspend = this::suspendIfIdle;
    private final Runnable mTimeout = this::failure;
    private final ArrayList<String> mHistory = new ArrayList<>();
    private final Map<String, Consumer<String>> mScripts = new HashMap<>();
    private final Map<String, String> mValues = new HashMap<>();
    private Context mContext;
    private Consumer<View> mChanged;
    private PageLoadObserver mObserver;
    private Predicate<String> mBrowser = url -> false;
    private Predicate<String> mDesktopPolicy = url -> false;
    private Predicate<String> mJavaScript = url -> true;
    private Predicate<String> mAutoDarkening = url -> false;
    private boolean mAppliedDarkening;
    private final String mDarkStyle = "vium-dark-" + java.util.UUID.randomUUID();
    private SurfaceView mView;
    private FrameLayout mViewport;
    private ModalDialogManager mDialogs;
    private boolean mCredentialUiVisible;
    private final ModalDialogManager.ModalDialogManagerObserver mLayerObserver =
            new ModalDialogManager.ModalDialogManagerObserver() {
                @Override public void onDialogAdded(PropertyModel model) {
                    if (mView != null) mView.setZOrderOnTop(false);
                }
                @Override public void onLastDialogDismissed() {
                    if (mView != null) mView.setZOrderOnTop(!mCredentialUiVisible);
                }
            };

    @Override public boolean reserveMessageSpace(Rect bounds) {
        if (mViewport == null) return false;
        int inset = 0;
        if (bounds != null) {
            if (!interactive() || mFullscreen != null || !mViewport.isAttachedToWindow()) return false;
            int[] location = new int[2];
            mViewport.getLocationInWindow(location);
            inset = Math.max(0, bounds.bottom - location[1]);
            if (inset > mViewport.getHeight() / 2) inset = 0;
        }
        if (mViewport.getPaddingTop() != inset) mViewport.setPadding(0,inset,0,0);
        return inset != 0;
    }

    @Override public void setCredentialUiVisible(boolean visible) {
        mCredentialUiVisible = visible;
        updateSurfaceOrder();
    }

    private void updateSurfaceOrder() {
        if (mView != null) mView.setZOrderOnTop(!mCredentialUiVisible && (mDialogs == null || !mDialogs.isShowing()));
    }

    private void observeDialogs(Context context) {
        if (mDialogs != null) mDialogs.removeObserver(mLayerObserver);
        mDialogs = null;
        while (context instanceof android.content.ContextWrapper wrapper
                && !(context instanceof ModalDialogManagerHolder)) context = wrapper.getBaseContext();
        if (context instanceof ModalDialogManagerHolder holder) mDialogs = holder.getModalDialogManager();
        if (mDialogs != null) mDialogs.addObserver(mLayerObserver);
        updateSurfaceOrder();
    }
    private View mNotice;
    private Messenger mService;
    private NavigationRequest mNext;
    private String mUrl;
    private String mPending;
    private String mTitle;
    private String mSecureOrigin;
    private byte[][] mCertificates;
    private boolean mLoaded;
    private boolean mPrintPending;
    private PluginDocument mPrint;
    private final Runnable mSoundChanged = this::refreshSound;
    private int mPosition = -1;
    private int mTarget = -1;
    private int mScriptsSent;
    private int mScroll;
    private float mProgress;
    private boolean mBound;
    private long mBoundUpdate;
    private final Runnable mCheckUpdate = this::checkUpdate;
    private boolean mReady;
    private boolean mClosed;
    private boolean mHidden;
    private boolean mNeedsReload;
    private boolean mDesktop;
    private boolean mTransferred;
    private boolean mNative;
    private boolean mUnhealthy;
    private boolean mRestoring;
    private boolean mWindow = true;

    private final WebViewSitePermissions mSites;
    private final WebViewPermissionRequests mPermissions;
    private BooleanSupplier mProtectedMediaPolicy = () -> true;
    private final WebViewFileChooser mFiles = new WebViewFileChooser(() -> mObserver);
    private final WebViewAutofillInteraction mFill = new WebViewAutofillInteraction(
            () -> this.mAutofill, v -> false, () -> mUrl);
    private final WebViewCredentialInteraction mLogin = new WebViewCredentialInteraction(
            () -> this.mCredentials, v -> false, () -> mUrl);
    private PageCredentialDelegate mCredentials;
    private PageAutofillDelegate mAutofill;
    private PageJavaScriptDialogRequest mDialog;
    private PageHttpAuthRequest mAuth;
    private int mAuthId;
    private long mAuthDeadline;
    private final Map<Integer,Object> mPermissionTokens = new HashMap<>();
    private java.util.function.ToDoubleFunction<String> mZoom;
    private String mAgent;
    private int mDocument;
    private android.graphics.Bitmap mThumbnail;
    private record Fullscreen(FrameLayout host, ViewGroup parent, int index,
            ViewGroup.LayoutParams layout) {}
    private Fullscreen mFullscreen;
    private boolean mMuted;
    private WebViewReaderPage mReader;
    private Runnable mReaderClosed;
    private boolean mReaderShown;
    private int mReaderGeneration;

    @Override public boolean openReaderPage(String source, String shell, String article,
            Consumer<Float> onFontScaleChanged, Runnable onShown, Runnable onClosed) {
        if (mReader != null || !interactive() || mPending != null || !source.equals(mUrl)) return false;
        int generation = ++mReaderGeneration;
        try {
            mReaderProfileUsed.run();
            mReader = new WebViewReaderPage(mContext,mProfile,article,
                    url -> {
                        if (generation == mReaderGeneration && mReaderShown && web(url)) navigate(request(url));
                    }, scale -> {
                        if (generation == mReaderGeneration && mReaderShown) onFontScaleChanged.accept(scale);
                    }, () -> {
                        if (generation != mReaderGeneration || mReader == null) return;
                        if (!interactive() || !source.equals(mUrl) || mPending != null) {
                            closeReader(false);
                            return;
                        }
                        cancelRequests();
                        mReaderShown = true;
                        setEngineActive(false);
                        mChanged.accept(mReader.getView());
                        if (generation == mReaderGeneration) onShown.run();
                    }, () -> {
                        if (generation == mReaderGeneration) closeReader(true);
                    });
            mReaderClosed = onClosed;
            mReader.load(shell);
            return true;
        } catch (IllegalStateException | IllegalArgumentException | UnsupportedOperationException error) {
            mReaderClosed = null;
            closeReader(false);
            return false;
        }
    }

    private void closeReader(boolean restore) {
        if (mReader == null) return;
        mReaderGeneration++;
        var page = mReader;
        var done = mReaderClosed;
        boolean shown = mReaderShown;
        mReader = null;
        mReaderShown = false;
        mReaderClosed = null;
        if (page.getView().getParent() instanceof android.view.ViewGroup parent) parent.removeView(page.getView());
        page.close();
        if (restore && shown && !mClosed) {
            mChanged.accept(mViewport);
            setEngineActive(!mHidden);
        }
        if (done != null) done.run();
    }

    @Override public boolean isShowingReaderPage() { return mReaderShown; }
    @Override public void updateReaderPage(String script) {
        if (mReaderShown) mReader.update(script,ignored -> {});
    }

    private void setEngineActive(boolean active) {
        Bundle args = new Bundle();
        args.putBoolean("active",active);
        send("active",args);
    }

    private boolean interactive() {
        return mBound && !mReaderShown && !mNative && !mHidden && !mClosed && !mUnhealthy && web(mUrl)
                && mView != null && mView.isAttachedToWindow();
    }

    private String origin() {
        return interactive() && mPending == null ? WebViewPermissionRequests.secureOrigin(mUrl) : null;
    }

    private boolean trustedForm(String url, int document) {
        return mProfile == null && mLoaded && !mCertificateError
                && mThreat == ConnectionMaliciousContentStatus.NONE && interactive() && mPending == null
                && document == mDocument && url != null && url.equals(mUrl)
                && url.startsWith("https://") && mJavaScript.test(url);
    }

    private void auth(int id,String host,String address) {
        String page = mPending == null ? mUrl : mPending;
        if (!mBound || mHidden || mClosed || mNative || mReaderShown || mNetworkBlocked || !web(page)
                || host == null || !host.equalsIgnoreCase(Uri.parse(page).getHost())
                || mAuth != null || mDialog != null || mCredentialUiVisible || mView == null
                || !mView.isAttachedToWindow() || mCertificateError
                || mThreat != ConnectionMaliciousContentStatus.NONE
                || (address != null && !java.util.Objects.equals(WebViewPermissionRequests.httpOrigin(page,true),
                        WebViewPermissionRequests.httpOrigin(address,true)))) {
            answer(id,new Bundle());
            return;
        }
        mAuthId = id;
        mAuthDeadline = android.os.SystemClock.elapsedRealtime() + 120000;
        int doc = mDocument;
        int generation = mGeneration;
        mAuth = new PageHttpAuthRequest(host,!page.startsWith("https://"),
                (username,password) -> {
                    if (generation != mGeneration || id != mAuthId || doc != mDocument) return;
                    Bundle data = new Bundle();
                    if (!mHidden && page.equals(mPending == null ? mUrl : mPending)
                            && android.os.SystemClock.elapsedRealtime() < mAuthDeadline
                            && username.length() <= 4096 && password.length() <= 4096) {
                        data.putString("username",username);
                        data.putString("password",password);
                    }
                    completeAuth(id,data,true);
                },() -> {
                    if (generation == mGeneration) completeAuth(id,new Bundle(),true);
                });
        PageHttpAuthRequest request = mAuth;
        mHandler.postDelayed(() -> {
            if (mAuth == request) completeAuth(id,new Bundle(),true);
        },120000);
        mHandler.removeCallbacks(mTimeout);
        mObserver.onPageHttpAuthRequested(request);
    }

    private void completeAuth(int id,Bundle data,boolean respond) {
        if (mAuth == null || mAuthId != id) return;
        var request = mAuth;
        mAuth = null;
        mAuthId = 0;
        if (respond) answer(id,data);
        mObserver.onPageHttpAuthFinished(request);
    }

    private void cancelRequests() {
        completeAuth(mAuthId,new Bundle(),false);
        mBusyFiles = false;
        mFiles.cancel();
        mPermissions.cancelAll();
        mPermissionTokens.clear();
        if (mDialog != null) {
            var old = mDialog;
            mDialog = null;
            mObserver.onPageJavaScriptDialogCanceled(old);
        }
        if (mFullscreen != null) {
            send("exit",new Bundle());
            leaveFullscreen();
        }
        if (mService != null) send("cancelRequests", new Bundle());
    }

    private void answer(int id, Bundle data) {
        data.putInt("id", id);
        send("response", data);
    }

    private static android.os.ResultReceiver remoteCallback(android.os.ResultReceiver callback) {
        var parcel = android.os.Parcel.obtain();
        try {
            callback.writeToParcel(parcel,0);
            parcel.setDataPosition(0);
            return android.os.ResultReceiver.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    private void permission(int id, Bundle args) {
        var kinds = java.util.EnumSet.noneOf(PagePermissionRequest.Kind.class);
        var requested = args.getStringArray("kinds");
        if (origin() == null || requested == null || requested.length == 0 || mPermissionTokens.containsKey(id)) {
            answer(id, new Bundle());
            return;
        }
        for (String name : requested) {
            switch (name) {
                case "PROTECTED_MEDIA_IDENTIFIER" -> kinds.add(PagePermissionRequest.Kind.PROTECTED_MEDIA_IDENTIFIER);
                case "LOCATION" -> kinds.add(PagePermissionRequest.Kind.LOCATION);
                case "CAMERA" -> kinds.add(PagePermissionRequest.Kind.CAMERA);
                case "MICROPHONE" -> kinds.add(PagePermissionRequest.Kind.MICROPHONE);
                default -> { answer(id, new Bundle()); return; }
            }
        }
        String source = args.getString("origin", "");
        if (!origin().equals(WebViewPermissionRequests.secureOrigin(source))) {
            answer(id, new Bundle());
            return;
        }
        var token = new Object();
        mPermissionTokens.put(id,token);
        mPermissions.requestFromPlugin(mView,token,source,kinds,granted -> {
            if (mPermissionTokens.get(id) != token) return;
            if (!granted || !interactive()) {
                mPermissionTokens.remove(id);
                answer(id,new Bundle());
                return;
            }
            var required = new ArrayList<String>();
            if (kinds.contains(PagePermissionRequest.Kind.CAMERA)) required.add(android.Manifest.permission.CAMERA);
            if (kinds.contains(PagePermissionRequest.Kind.MICROPHONE)) required.add(android.Manifest.permission.RECORD_AUDIO);
            if (kinds.contains(PagePermissionRequest.Kind.LOCATION)) {
                required.add(android.Manifest.permission.ACCESS_COARSE_LOCATION);
                required.add(android.Manifest.permission.ACCESS_FINE_LOCATION);
            }
            String pkg = EngineRegistry.packageName(mEngine);
            var callback = new android.os.ResultReceiver(mHandler) {
                @Override protected void onReceiveResult(int code, Bundle ignored) {
                    if (mPermissionTokens.get(id) != token) return;
                    mPermissionTokens.remove(id);
                    Bundle data = new Bundle();
                    data.putBoolean("allow",code == 1 && interactive()
                            && java.util.Objects.equals(origin(), WebViewPermissionRequests.secureOrigin(source)));
                    answer(id,data);
                }
            };
            boolean hasGrants = true;
            for (String permission : required) {
                if (android.Manifest.permission.ACCESS_FINE_LOCATION.equals(permission)) continue;
                if (mApp.getPackageManager().checkPermission(permission,pkg) != 0) hasGrants = false;
            }
            if (hasGrants) {
                callback.send(1,null);
            } else {
                try {
                    var intent = new android.content.Intent().setClassName(pkg,"vium.engine.PermissionActivity")
                            .putExtra("permissions",required.toArray(new String[0])).putExtra("callback",remoteCallback(callback));
                    if (!(mContext instanceof android.app.Activity)) intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    mContext.startActivity(intent);
                } catch (RuntimeException error) { callback.send(0,null); }
            }
        });
    }

    private void files(int id, Bundle args) {
        if (!interactive() || mPending != null) { answer(id,new Bundle()); return; }
        var types = args.getStringArray("types");
        int document = mDocument;
        mBusyFiles = true;
        mFiles.request(uris -> {
            if (document != mDocument || mClosed) return;
            if (uris == null || uris.length > 64 || !interactive()) {
                mBusyFiles = false;
                answer(id,new Bundle());
                return;
            }
            java.util.concurrent.ForkJoinPool.commonPool().execute(() -> {
                var opened = new ArrayList<android.os.ParcelFileDescriptor>();
                var names = new ArrayList<String>();
                var mimes = new ArrayList<String>();
                try {
                    var resolver = mApp.getContentResolver();
                    for (var uri : uris) {
                        if (!"content".equals(uri.getScheme())) throw new java.io.IOException();
                        var file = resolver.openFileDescriptor(uri, "r");
                        if (file == null) throw new java.io.IOException();
                        opened.add(file);
                        String column = android.provider.OpenableColumns.DISPLAY_NAME;
                        try (var cursor = resolver.query(uri,new String[]{column},null,null,null)) {
                            String name = cursor != null && cursor.moveToFirst() ? cursor.getString(0) : null;
                            names.add(name == null || name.length() > 200 ? "upload" : name);
                        }
                        mimes.add(resolver.getType(uri));
                    }
                } catch (RuntimeException | java.io.IOException error) { names.clear(); }
                new Handler(Looper.getMainLooper()).post(() -> {
                    try {
                        if (document != mDocument || !mBound || mClosed) return;
                        mBusyFiles = false;
                        Bundle data = new Bundle();
                        if (interactive() && names.size() == uris.length) {
                            data.putParcelableArrayList("files",opened);
                            data.putStringArrayList("names",names);
                            data.putStringArrayList("mimes",mimes);
                        }
                        answer(id,data);
                    } finally {
                        for (var file : opened) try { file.close(); } catch (java.io.IOException ignored) {}
                    }
                });
            });
        }, args.getBoolean("multiple") ? PageFileChooserRequest.Mode.OPEN_MULTIPLE : PageFileChooserRequest.Mode.OPEN,
            types == null ? java.util.List.of() : java.util.Arrays.asList(types),
            args.getBoolean("capture"), false, null);
    }

    private void dialog(int id, Bundle args) {
        if (!interactive() || mDialog != null) { answer(id,new Bundle()); return; }
        PageJavaScriptDialogRequest.Type type;
        try { type = PageJavaScriptDialogRequest.Type.valueOf(args.getString("kind","")); }
        catch (IllegalArgumentException unsupported) { answer(id,new Bundle()); return; }
        int document = mDocument;
        mDialog = new PageJavaScriptDialogRequest(type,mUrl,args.getString("origin",mUrl),
                args.getString("message",""),args.getString("initial"),text -> {
                    if (document != mDocument || mDialog == null) return;
                    mDialog = null;
                    Bundle data = new Bundle();
                    if (text != null) data.putString("value",text);
                    answer(id,data);
                });
        mObserver.onPageJavaScriptDialogRequested(mDialog);
    }

    private void receiveDownload(Bundle args) {
        android.os.ParcelFileDescriptor fd = args.getParcelable("body");
        String url = args.getString("url");
        if (fd == null) return;
        boolean framed = args.getBoolean("framed");
        var stream = new java.io.FilterInputStream(new android.os.ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            final java.io.DataInputStream source = new java.io.DataInputStream(in);
            volatile boolean read;
            int remaining;
            @Override public int read() throws java.io.IOException {
                byte[] one = new byte[1];
                return read(one,0,1) < 0 ? -1 : one[0] & 255;
            }
            @Override public int read(byte[] b, int off, int len) throws java.io.IOException {
                if (len == 0) return 0;
                read = true;
                if (!framed) return source.read(b,off,len);
                if (remaining == -1) return -1;
                if (remaining == 0) {
                    remaining = source.readInt();
                    if (remaining < 0 || remaining > 65536) throw new java.io.IOException("Invalid download block");
                    if (remaining == 0) {
                        remaining = -1;
                        return -1;
                    }
                }
                int count = source.read(b,off,Math.min(len,remaining));
                if (count < 0) throw new java.io.EOFException();
                remaining -= count;
                return count;
            }
        };
        boolean continuing = args.getBoolean("continuing") && mTransfers > 0 && mBound
                && !mClosed && !mNetworkBlocked && !mUnhealthy;
        if ((!interactive() && !continuing) || !web(url)) {
            try { stream.close(); } catch (java.io.IOException ignored) {}
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!stream.read) try { stream.close(); } catch (java.io.IOException ignored) {}
        }, 300000);
        if (url.equals(mPending)) finish(url,false);
        mObserver.onPageDownloadRequested(new PageDownloadRequest(url,mAgent,args.getString("disposition"),
                args.getString("mime"),args.getLong("length",-1),false,true,false,null,stream));
    }

    @Override public String getUserAgentForExplicitDownload() {
        return mAgent == null ? "Vium/" + mEngine : mAgent;
    }

    @Override public PageDownloadRequest.RequestCookies getCookiesForExplicitDownload(String url) {
        return web(url) ? new PageDownloadRequest.RequestCookies("") : null;
    }

    @Override public void setCredentialDelegate(PageCredentialDelegate delegate) {
        if (mCredentials != delegate) mLogin.invalidate();
        mCredentials = delegate;
    }
    @Override public void setAutofillDelegate(PageAutofillDelegate delegate) {
        if (mAutofill != delegate) mFill.invalidate();
        mAutofill = delegate;
    }
    @Override public void setProtectedMediaIdentifierPolicy(BooleanSupplier policy) {
        mProtectedMediaPolicy = policy;
        mPermissions.setProtectedMediaIdentifierPolicy(policy);
    }

    @Override public PagePermissionSettings getPagePermissionSettings() {
        String source = origin();
        return source == null ? null : mSites.getSettings(mPermissions,source,
                mCapabilities.protectedMedia() && mProtectedMediaPolicy.getAsBoolean());
    }
    @Override public boolean resetPagePermissionSettings(String source) {
        if (!source.equals(origin())) return false;
        cancelRequests();
        mSites.reset(source);
        return true;
    }
    @Override public boolean revokePageOneTimePermission(String source, PagePermissionRequest.Kind kind) {
        return source.equals(origin()) && mSites.revokeOneTimeGrant(mPermissions,source,kind);
    }

    @Override public boolean supportsPageZoom() { return mScriptSupport; }
    @Override public String getPageZoomHost() { return WebViewPageZoom.getHost(mUrl); }
    @Override public void setPageZoomPolicy(java.util.function.ToDoubleFunction<String> scale) {
        mZoom = scale;
        refreshPageZoom();
    }
    @Override public void refreshPageZoom() {
        String host = getPageZoomHost();
        if (host == null || mZoom == null || !supportsPageZoom() || mPending != null) return;
        double scale = mZoom.applyAsDouble(host);
        if (scale == 1.0) scale = mZoomPercent / 100.0;
        if (!Double.isFinite(scale) || scale <= 0) return;
        if (mCapabilities.nativeZoom()) {
            Bundle options = new Bundle();
            options.putDouble("scale",scale);
            send("zoom",options);
        } else {
            evaluatePageScript(mUrl,WebViewPageZoom.script(host,scale),r -> {});
        }
    }
    @Override public boolean supportsAudioMuting() { return mScriptSupport; }
    @Override public boolean isAudioMuted() {
        return mMuted || (web(mUrl) && mSites.isSoundBlocked(mUrl))
                || (web(mPending) && mSites.isSoundBlocked(mPending));
    }
    @Override public void setBrowserPageAudioMuted(boolean muted) {
        mMuted = muted;
        refreshSound();
    }
    private void refreshSound() {
        Bundle data = new Bundle();
        data.putBoolean("muted",isAudioMuted());
        send("mute",data);
    }
    @Override public void setSiteAudioMuted(String url, boolean muted) {
        if (!mClosed && web(url)) mSites.setSoundMuted(url,muted,mPrivate);
    }
    @Override public android.graphics.Bitmap captureThumbnail(float scale) {
        return mNative || mThumbnail == null ? null : mThumbnail.copy(android.graphics.Bitmap.Config.ARGB_8888,false);
    }
    private void enterFullscreen() {
        if (mFullscreen != null) return;
        if (!interactive() || !(mView.getParent() instanceof ViewGroup parent)) {
            send("exit",new Bundle());
            return;
        }
        reserveMessageSpace(null);
        var host = new FrameLayout(mContext);
        host.setBackgroundColor(android.graphics.Color.BLACK);
        host.setFocusableInTouchMode(true);
        var state = new Fullscreen(host,parent,parent.indexOfChild(mView),mView.getLayoutParams());
        mFullscreen = state;
        if (!mObserver.onPageFullscreenRequested(host)) {
            mFullscreen = null;
            send("exit",new Bundle());
            return;
        }
        if (mFullscreen != state) return;
        if (mView.getParent() != parent) {
            exitPageFullscreen();
            return;
        }
        parent.removeView(mView);
        host.addView(mView,ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT);
        mView.requestFocus();
    }

    private void leaveFullscreen() {
        var state = mFullscreen;
        if (state == null) return;
        mFullscreen = null;
        if (mView != null && mView.getParent() == state.host()) {
            state.host().removeView(mView);
            if (!mClosed) {
                var parent = state.parent();
                parent.addView(mView,Math.min(parent.getChildCount(),state.index()),state.layout());
            }
        }
        mObserver.onPageFullscreenExited(state.host());
    }

    @Override public View getPageFullscreenSurface() {
        return mFullscreen != null ? mFullscreen.host() : null;
    }
    @Override public boolean exitPageFullscreen() {
        if (mFullscreen == null) return false;
        send("exit", new Bundle());
        leaveFullscreen();
        return true;
    }

    PluginPageSession(Context context, String engine, Consumer<View> changed, PageLoadObserver observer,
            WebViewSitePermissions sites, String profile, boolean privateMode, Runnable released, PageSessionFactory children, Runnable readerProfileUsed) {
        mReaderProfileUsed = readerProfileUsed;
        mChildren = children;
        mProfile = profile;
        mPrivate = privateMode;
        mReleased = released;
        var prefs = EngineRegistry.prefs(context);
        mDefaultDesktop = prefs.getBoolean("desktop:" + engine,false);
        mZoomPercent = prefs.getInt("zoom:" + engine,100);
        mSuspendDelay = prefs.getInt("sleep:" + engine,0) * 60000L;
        mMuted = prefs.getBoolean("mute:" + engine,false);
        mSites = sites;
        mSites.addSoundObserver(mSoundChanged);
        mPermissions = new WebViewPermissionRequests(sites, () -> mObserver, v -> v == mView ? origin() : null);
        mEngine = engine;
        mCapabilities = EngineRegistry.capabilities(EngineRegistry.installed(context,engine),engine);
        mScriptSupport = mCapabilities.scripts();
        mApp = context.getApplicationContext();
        mContext = context;
        mChanged = changed;
        mObserver = observer;
        WebViewProfileSessions.registerPlugin(this,mPrivate);
    }

    String engineId() { return mEngine; }

    private static boolean web(String url) {
        if (url == null || url.length() > 64000) return false;
        Uri parsed = Uri.parse(url);
        return ("https".equals(parsed.getScheme()) || "http".equals(parsed.getScheme()))
                && parsed.getHost() != null && parsed.getUserInfo() == null;
    }

    private android.content.Intent pluginService() {
        var intent = EngineRegistry.service(mEngine);
        if (!mCapabilities.dedicatedProcess()) return intent;
        int slot = -1;
        long oldest = Long.MAX_VALUE;
        for (int i = 0; i < 6; ++i) {
            var other = sServoPages.get(i);
            if (other == null) {
                slot = i;
                break;
            }
            if (other.canSuspend() && other.mHiddenSince < oldest) {
                slot = i;
                oldest = other.mHiddenSince;
            }
        }
        if (slot < 0) return null;
        var old = sServoPages.get(slot);
        if (old != null) old.suspendIfIdle();
        sServoPages.put(slot,this);
        return intent.setClassName(EngineRegistry.packageName(mEngine),"vium.engine.ServoService$Page" + slot);
    }

    void setNetworkBlocked(boolean blocked) {
        if (mClosed || mNetworkBlocked == blocked) return;
        mNetworkBlocked = blocked;
        if (blocked) {
            boolean restore = mLoaded && !mSubmitted && !mEditing && web(mUrl);
            disconnect();
            if (restore) {
                mTarget = mPosition;
                mNext = request(mUrl);
                mRestoring = true;
            } else if (mPending != null) {
                mNext = null;
                finish(mPending,false);
            }
        } else if (!mNative && mView != null && mView.isAttachedToWindow()) {
            bind();
        }
    }

    @Override public InteractionTracker startInteractionTracking() { return mTracker; }
    @Override public DiscardState getDiscardState() {
        return new DiscardState(mVisibility,mVisibilityTime,mNeedsReload || mSuspended);
    }
    @Override public VerticalScrollPosition getVerticalScrollPosition() {
        if (!mLoaded || mPosition < 0 || !mOffsets.containsKey(mPosition)) return null;
        int offset = mOffsets.get(mPosition);
        return new VerticalScrollPosition(offset,Math.max(offset,mMaxScroll));
    }
    @Override public boolean canSaveRecentOfflinePage() {
        return !mPrivate && !mSubmitted && !mEditing && !mCertificateError
                && mThreat == ConnectionMaliciousContentStatus.NONE && canSaveOfflinePage();
    }

    private boolean canSuspend() {
        return !(mPrivate && mCapabilities.dedicatedProcess())
                && mHidden && mBound && mLoaded && !mClosed && !mNative && !mReaderShown && !mRecovering
                && mTransfers == 0 && !mBusyFiles && !mSubmitted && !mEditing && !mMediaPlaying && !mCredentialUiVisible
                && mFullscreen == null && mPermissionTokens.isEmpty() && mDialog == null && mAuth == null
                && mPrint == null && !mPrintPending && mScripts.isEmpty()
                && mNext == null && mPending == null && web(mUrl);
    }

    boolean canReleaseStorage() {
        return mClosed || !mBound || (!mRecovering && !mReaderShown && !mEditing && !mSubmitted && !mBusyFiles
                && mTransfers == 0 && !mPrintPending && mPrint == null && !mCredentialUiVisible
                && mDialog == null && mAuth == null && mPermissionTokens.isEmpty()
                && mFullscreen == null && !mMediaPlaying && mPending == null && mNext == null);
    }

    void clearProcessCache(Consumer<Boolean> done) {
        if (mClosed || !mBound) {
            done.accept(true);
            return;
        }
        if (mService == null) {
            done.accept(false);
            return;
        }
        Handler handler = new Handler(Looper.getMainLooper());
        boolean[] replied = {false};
        Consumer<Boolean> finish = ok -> {
            if (replied[0]) return;
            replied[0] = true;
            handler.removeCallbacksAndMessages(null);
            done.accept(ok);
        };
        Bundle data = new Bundle();
        data.putParcelable("reply",remoteCallback(new android.os.ResultReceiver(handler) {
            @Override protected void onReceiveResult(int code,Bundle ignored) { finish.accept(code == 1); }
        }));
        handler.postDelayed(() -> finish.accept(false),10000);
        send("clearCache",data);
    }

    void releaseStorage() {
        if (mClosed || !mBound) return;
        mStoragePaused = true;
        mStorageReleased = !mNative && web(mUrl);
        disconnect();
    }

    void storageReady() {
        if (mClosed || !mStoragePaused) return;
        mStoragePaused = false;
        if (mNative || mView == null) return;
        if (mStorageReleased && mNext == null) {
            mStorageReleased = false;
            mRestoring = true;
            mUnhealthy = true;
            mView.setVisibility(View.INVISIBLE);
            var notice = new TextView(mContext);
            notice.setGravity(android.view.Gravity.CENTER);
            notice.setPadding(48,48,48,48);
            notice.setText(java.util.Locale.getDefault().getLanguage().equals("zh")
                    ? "网站数据清理已结束。点按重新加载页面。" : "Site data cleanup finished. Tap to reload.");
            notice.setOnClickListener(v -> reload(false));
            mNotice = notice;
            mChanged.accept(notice);
            return;
        }
        mStorageReleased = false;
        mSuspended = mHidden;
        if (!mHidden && mView.isAttachedToWindow() && mView.getHolder().getSurface().isValid()) bind();
    }

    void trimMemory() {
        if (mClosed || !mHidden) return;
        mThumbnail = null;
        if (android.os.SystemClock.elapsedRealtime() - mHiddenSince > 30000) suspendIfIdle();
    }

    private void suspendIfIdle() {
        if (!canSuspend()) return;
        mSuspended = true;
        disconnect();
        mRestoring = true;
        mTarget = mPosition;
        mNext = request(mUrl);
    }

    private void bind() {
        if (!mPrivate && EngineData.locked(mEngine)) {
            mStoragePaused = true;
            return;
        }
        if (mNetworkBlocked || mBound || mClosed || mUnhealthy || (mHidden && mSuspended)) return;
        mSuspended = false;
        int generation = ++mGeneration;
        mClient = new Messenger(new Handler(Looper.getMainLooper(), message -> {
            if (generation == mGeneration && mBound && !mClosed) return receive(message);
            Bundle stale = message.getData();
            SurfaceControlViewHost.SurfacePackage surface = stale.getParcelable("surface");
            if (surface != null) surface.release();
            android.os.ParcelFileDescriptor body = stale.getParcelable("body");
            if (body != null) try { body.close(); } catch (java.io.IOException ignored) {}
            return true;
        }));
        try {
            var installed = EngineRegistry.installed(mApp,mEngine);
            var available = EngineRegistry.capabilities(installed,mEngine);
            if (installed == null || (mProfile != null
                    && !(mPrivate ? available.privateMode() : available.isolatedProfiles()))) {
                failure();
                return;
            }
            var intent = pluginService();
            if (intent == null) {
                failure(false);
                return;
            }
            mBoundUpdate = installed == null ? 0L : installed.lastUpdateTime;
            mBound = intent != null && installed != null
                    && mApp.bindService(intent,this,Context.BIND_AUTO_CREATE | Context.BIND_INCLUDE_CAPABILITIES);
        } catch (SecurityException | IllegalArgumentException denied) {
            mBound = false;
        }
        if (!mBound) failure();
        else mHandler.postDelayed(mTimeout, 45000);
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        if (!mNative && !mUnhealthy) bind();
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        attachSurface();
    }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        mReady = false;
        mHandler.removeCallbacks(mTimeout);
    }

    private void attachSurface() {
        if (mService == null || mNative || mView == null || mView.getHostToken() == null
                || !mView.getHolder().getSurface().isValid() || mView.getDisplay() == null
                || mView.getWidth() == 0 || mView.getHeight() == 0) return;
        Bundle args = new Bundle();
        args.putString("profile",mProfile);
        args.putBoolean("private",mPrivate);
        args.putBinder("token", mView.getHostToken());
        args.putInt("display", mView.getDisplay().getDisplayId());
        args.putInt("width", mView.getWidth());
        args.putInt("height", mView.getHeight());
        if (!mReady) {
            mHandler.removeCallbacks(mTimeout);
            mHandler.postDelayed(mTimeout,45000);
        }
        send("attach", args);
    }

    @Override public void onServiceConnected(ComponentName component, IBinder binder) {
        if (mClosed || !mBound || mRecovering) return;
        mService = new Messenger(binder);
        attachSurface();
    }

    private boolean mRecovering;

    private void checkUpdate() {
        if (!mBound || mClosed || mUnhealthy || !mRecovering) return;
        var installed = EngineRegistry.installed(mApp,mEngine);
        long now = android.os.SystemClock.elapsedRealtime();
        boolean upgraded = installed != null && installed.lastUpdateTime != mBoundUpdate;
        if (installed == null || (!upgraded && mLastCrash != 0 && now - mLastCrash < 60000)) {
            failure();
            return;
        }
        if (mSubmitted || mEditing || (mNext != null && mNext.hasPostData())) {
            mNext = null;
            failure(false);
            return;
        }
        if (!upgraded) mLastCrash = now;
        String interrupted = mPending;
        disconnect();
        if (mNative || mView == null) return;
        mRestoring = true;
        if (mNext == null) {
            String target = web(interrupted) ? interrupted : mUrl;
            if (web(target)) {
                if (target.equals(mUrl)) mTarget = mPosition;
                mNext = request(target);
            }
        }
        if (mView.isAttachedToWindow() && mView.getHolder().getSurface().isValid()) bind();
    }

    private void serviceLost() {
        if (!mBound || mClosed || mUnhealthy || mRecovering) return;
        mRecovering = true;
        mGeneration++;
        mReady = false;
        mService = null;
        clearSecurity();
        mObserver.onPageSecurityStateChanged();
        leaveFullscreen();
        mHandler.removeCallbacks(mTimeout);
        mHandler.postDelayed(mCheckUpdate,1500);
    }

    @Override public void onServiceDisconnected(ComponentName component) { serviceLost(); }
    @Override public void onBindingDied(ComponentName component) { serviceLost(); }
    @Override public void onNullBinding(ComponentName component) { failure(); }

    private void send(String action, Bundle args) {
        if (mService == null) return;
        Message msg = Message.obtain();
        args.putString("action", action);
        msg.setData(args);
        msg.replyTo = mClient;
        try {
            mService.send(msg);
        } catch (RemoteException dead) {
            if (!"close".equals(action)) serviceLost();
        }
    }

    private void disconnect() {
        mHandler.removeCallbacks(mCheckUpdate);
        mHandler.removeCallbacks(mSuspend);
        mHandler.removeCallbacks(mSample);
        mRecovering = false;
        mTransfers = 0;
        mRestoreToken++;
        mGeneration++;
        mReady = false;
        mBusyFiles = false;
        leaveFullscreen();
        clearSecurity();
        mLoaded = false;
        closeReader(false);
        mDocument++;
        cancelRequests();
        mFill.invalidate();
        mLogin.invalidate();
        mThumbnail = null;
        if (mCapabilities.dedicatedProcess()) sServoPages.values().remove(this);
        mHandler.removeCallbacks(mTimeout);
        send("close", new Bundle());
        mService = null;
        if (mBound) mApp.unbindService(this);
        mBound = false;
        mClient = null;
        var scripts = new ArrayList<>(mScripts.values());
        mScripts.clear();
        for (var callback : scripts) callback.accept(null);
    }

    private void failure() { failure(true); }

    private void failure(boolean disable) {
        if (mClosed || mUnhealthy) return;
        mUnhealthy = true;
        if (disable && !mPrivate) EngineRegistry.reset(mApp,mEngine);
        mNext = null;
        disconnect();
        String retry = mPending == null ? mUrl : mPending;
        if (mPending != null) finish(mPending, false);
        if (mView != null) mView.setVisibility(View.INVISIBLE);
        var notice = new TextView(mContext);
        notice.setGravity(android.view.Gravity.CENTER);
        notice.setPadding(48,48,48,48);
        notice.setText(java.util.Locale.getDefault().getLanguage().equals("zh")
                ? "当前页面已中断。点按重新打开，未保存的输入可能丢失。"
                : "Page interrupted. Tap to reopen. Unsaved input may be lost.");
        notice.setOnClickListener(v -> {
            if (mClosed || mView == null) return;
            mUnhealthy = false;
            mNotice = null;
            mView.setVisibility(View.VISIBLE);
            mChanged.accept(mViewport);
            mLastCrash = 0;
            if (mNext == null && web(retry)) {
                if (retry.equals(mUrl)) mTarget = mPosition;
                loadRestoreFallback(retry);
            }
            if (mView.isAttachedToWindow()) bind();
        });
        mNotice = notice;
        mChanged.accept(notice);
    }

    private void openWindow(String url, boolean gesture) {
        if (!web(url) || !interactive() || mPending != null || (!gesture && !mPopups.test(mUrl))) return;
        var completion = new java.util.concurrent.CompletableFuture<Boolean>();
        PageSession[] child = new PageSession[1];
        PageSessionFactory factory = (context,change,observer) -> {
            if (child[0] != null || completion.isDone() || mClosed) throw new IllegalStateException();
            child[0] = mChildren.forUrl(url).create(context,change,observer);
            return child[0];
        };
        boolean accepted = false;
        try {
            if (mObserver.onPageWindowRequested(new org.chromium.chrome.browser.engine.PageWindowRequest(
                    false,factory,completion)) && child[0] != null && child[0].canNavigate(request(url))) {
                child[0].navigate(request(url));
                accepted = true;
            }
        } finally {
            completion.complete(accepted);
            if (!accepted && child[0] != null) child[0].close();
        }
    }

    private boolean receive(Message message) {
        Bundle values = message.getData();
        String event = values.getString("event", "");
        String value = values.getString("value", "");
        if ("retiring".equals(event) && mCapabilities.dedicatedProcess() && !mReady) {
            if (++mRetiringAttempts > 6) {
                failure(false);
                return true;
            }
            disconnect();
            int generation = mGeneration;
            mHandler.postDelayed(() -> {
                if (generation == mGeneration && !mClosed && !mNative && mView != null
                        && mView.isAttachedToWindow() && mView.getHolder().getSurface().isValid()) bind();
            },150L * mRetiringAttempts);
            return true;
        }
        if ("surface".equals(event)) {
            SurfaceControlViewHost.SurfacePackage surface = values.getParcelable("surface");
            if (surface == null) return true;
            if (!mBound || mClosed || mView == null || !mView.isAttachedToWindow()
                    || !mView.getHolder().getSurface().isValid()) {
                surface.release();
                return true;
            }
            if (!java.util.Objects.equals(mProfile,values.getString("profile"))
                    || mPrivate != values.getBoolean("private")) {
                surface.release();
                failure();
                return true;
            }
            mRetiringAttempts = 0;
            mView.setChildSurfacePackage(surface);
            mHandler.removeCallbacks(mTimeout);
            mReady = true;
            setEngineActive(!mHidden && !mReaderShown);
            refreshSound();
            flush();
            return true;
        }
        if ("download".equals(event)) { receiveDownload(values); return true; }
        if (mClosed || !mBound || mNative) return true;
        if ("commit".equals(event) || "finish".equals(event) || "error".equals(event))
            mHandler.removeCallbacks(mTimeout);
        switch (event) {
            case "downloads": mTransfers = Math.max(0,values.getInt("count")); break;
            case "external": external(value); break;
            case "window": openWindow(value,values.getBoolean("gesture")); break;
            case "settled": queueSample(); break;
            case "touch":
                mTouched = true;
                mLastTouch = android.os.SystemClock.elapsedRealtime();
                mRestoreToken++;
                queueSample();
                mLogin.recordUserInteraction();
                mFill.recordUserInteraction();
                break;
            case "form": {
                String page = values.getString("url","");
                int doc = mDocument;
                if (!trustedForm(page,doc)) break;
                mEditing = true;
                boolean credential = values.getBoolean("login");
                Consumer<String> answer = text -> {
                    if (!trustedForm(page,doc)) return;
                    Bundle reply = new Bundle();
                    reply.putString("value",text);
                    reply.putString("url",page);
                    reply.putBoolean("login",credential);
                    reply.putString("token",values.getString("token"));
                    send("fill",reply);
                };
                if (credential) mLogin.accept(value,Uri.parse(page),() -> trustedForm(page,doc),answer);
                else mFill.accept(value,Uri.parse(page),1f,() -> trustedForm(page,doc),answer);
                break;
            }
            case "permission": permission(values.getInt("id"),values); break;
            case "auth": auth(values.getInt("id"),values.getString("host"),values.getString("address")); break;
            case "withdraw": {
                completeAuth(values.getInt("id"),new Bundle(),false);
                var token = mPermissionTokens.remove(values.getInt("id"));
                if (token != null) mPermissions.cancel(token,false);
                break;
            }
            case "files": files(values.getInt("id"),values); break;
            case "dialog": dialog(values.getInt("id"),values); break;
            case "thumbnail": if (!mPrivate) mThumbnail = values.getParcelable("bitmap"); break;
            case "agent": mAgent = value; break;
            case "fullscreen":
                if (Boolean.parseBoolean(value)) enterFullscreen();
                else leaveFullscreen();
                break;
            case "start":
                if (web(value)) start(value);
                break;
            case "commit":
                if (web(value)) commit(value, false);
                break;
            case "finish":
                if (web(value)) finish(value, true);
                break;
            case "error": finish(value, false); break;
            case "failure":
                if (mService != null) send("close",new Bundle());
                serviceLost();
                break;
            case "blocked":
                if (!web(value) || (!value.equals(mPending) && !value.equals(mUrl))) break;
                clearSecurity();
                mCertificateError = values.getBoolean("certificate");
                mThreat = switch (values.getString("reason","")) {
                    case "phishing" -> ConnectionMaliciousContentStatus.SOCIAL_ENGINEERING;
                    case "malware" -> ConnectionMaliciousContentStatus.MALWARE;
                    case "unwanted" -> ConnectionMaliciousContentStatus.UNWANTED_SOFTWARE;
                    default -> ConnectionMaliciousContentStatus.NONE;
                };
                mObserver.onPageSecurityStateChanged();
                break;
            case "title":
                mTitle = value;
                mObserver.onPageTitleChanged(mUrl, value);
                break;
            case "secure":
                clearSecurity();
                if (web(value)) mSecureOrigin = WebViewPermissionRequests.secureOrigin(value);
                mObserver.onPageSecurityStateChanged();
                break;
            case "certificate":
                readCertificates(value,values);
                break;
            case "progress":
                mProgress = Math.min(100, Math.max(0, Integer.parseInt(value))) / 100f;
                mObserver.onPageLoadProgressChanged(mProgress);
                break;
            case "scroll":
                int y = Integer.parseInt(value);
                mObserver.onPageVerticalScroll(y - mScroll);
                mScroll = y;
                queueSample();
                mObserver.onPageScrollOffsetChanged();
                break;
            case "link":
                if (web(mUrl) && web(value) && mView != null) {
                    mObserver.onPageLinkContextMenuRequested(
                            new PageLinkContextMenu(mView, mUrl, value, value, 0, 0));
                }
                break;
            case "find":
                int current = values.getInt("current");
                int total = values.getInt("total");
                if (mCapabilities.zeroBasedFind() && total > 0 && current < total) current++;
                mObserver.onFindResultAvailable(new FindNotificationDetails(total, new Rect(), current, true));
                break;
            default:
                var callback = mScripts.remove(event);
                if (callback != null) callback.accept(value);
        }
        return true;
    }

    private void queueSample() {
        if (!mLoaded || !mScriptSupport || mHidden) return;
        mHandler.removeCallbacks(mSample);
        mHandler.postDelayed(mSample,450);
    }

    private void samplePosition() {
        if (!mLoaded || !mReady || mPosition < 0 || !web(mUrl) || !mJavaScript.test(mUrl)) return;
        int index = mPosition;
        int document = mDocument;
        String url = mUrl;
        evaluatePageScript(url,"""
                (() => {
                  const field = document.activeElement;
                  const editing = !!field && (field.isContentEditable || field.matches('input,textarea,select'));
                  const playing = Array.from(document.querySelectorAll('audio,video')).some(m => !m.paused && !m.ended);
                  const root = document.scrollingElement || document.documentElement;
                  return [Math.max(0,Math.round(window.scrollY)),editing,playing,
                    Math.max(0,root.scrollHeight - root.clientHeight)];
                })()
                """, result -> {
            if (document != mDocument || index != mPosition || result == null || !mLoaded) return;
            try {
                var data = new org.json.JSONArray(result);
                mOffsets.put(index,Math.max(0,data.getInt(0)));
                mEditing |= data.getBoolean(1);
                mMediaPlaying = data.getBoolean(2);
                mMaxScroll = data.getInt(3);
                mObserver.onPageScrollOffsetChanged();
            } catch (org.json.JSONException ignored) {}
        });
    }

    private void readAppearance(String url) {
        if (!mJavaScript.test(url) || !mScriptSupport) return;
        int document = mDocument;
        evaluatePageScript(url,"(() => {" + WebViewThemeColor.READ_THEME_COLOR + "})()", result -> {
            if (result == null || document != mDocument || !mLoaded) return;
            try {
                int color = Integer.parseInt(result);
                if (color == mThemeColor) return;
                mThemeColor = color;
                mObserver.onPageThemeColorChanged(color);
            } catch (NumberFormatException ignored) {}
        });
    }

    private void restorePosition(String url, int y, int token, int attempt) {
        if (token != mRestoreToken || !mLoaded || !url.equals(mUrl) || !mJavaScript.test(url)
                || y < 1 || attempt > 4 || mClosed) return;
        String script = "(() => {if(location.href!==" + org.json.JSONObject.quote(url)
                + ")return -1;window.scrollTo({top:" + y + ",behavior:'instant'});"
                + "return Math.round(window.scrollY)})()";
        evaluatePageScript(url,script,result -> {
            if (result == null || token != mRestoreToken) return;
            try {
                int actual = Integer.parseInt(result);
                if (actual >= 0 && actual + 1 < y) mHandler.postDelayed(
                        () -> restorePosition(url,y,token,attempt + 1),200L << attempt);
            } catch (NumberFormatException ignored) {}
        });
    }

    private void start(String url) {
        closeReader(true);
        if (mPending == null) {
            mDocument++;
            mAppliedDarkening = false;
            mStorageGeneration = EngineData.generation(mEngine);
            mRestoreToken++;
            mHandler.removeCallbacks(mSample);
            mLastTouch = -1;
            mSubmitted = false;
            mThreat = ConnectionMaliciousContentStatus.NONE;
            mCertificateError = false;
            mEditedPreviously |= mEditing;
            mEditing = false;
            mMaxScroll = 0;
            mMediaPlaying = false;
            mScroll = 0;
            if (mThemeColor != 0) {
                mThemeColor = 0;
                mObserver.onPageThemeColorChanged(0);
            }
            cancelRequests();
            mLogin.onNavigationStarted(url);
            mFill.onNavigationStarted(url);
            mThumbnail = null;
            mProgress = 0;
            clearSecurity();
            mLoaded = false;
            mTitle = null;
            mObserver.onLoadStarted(true);
            mObserver.onPrimaryNavigationStarted(new PrimaryPageNavigation(
                    url, false, false, false, false, false, false, mNative));
            mObserver.onPageLoadStarted(url);
        }
        mPending = url;
        refreshSound();
    }

    private void commit(String url, boolean nativePage) {
        if (url.equals(mUrl) && mTarget < 0 && mPending == null) return;
        boolean back = mTarget >= 0 && mTarget < mPosition;
        boolean forward = mTarget > mPosition && mPosition >= 0;
        if (mTarget >= 0 && mTarget < mHistory.size()) {
            mPosition = mTarget;
            if (!url.equals(mHistory.get(mPosition))) mOffsets.remove(mPosition);
            mHistory.set(mPosition, url);
        } else if (!url.equals(mUrl)) {
            mOffsets.keySet().removeIf(index -> index > mPosition);
            mHistory.subList(mPosition + 1,mHistory.size()).clear();
            mHistory.add(url);
            if (mHistory.size() > 200) {
                mHistory.remove(0);
                var previous = new HashMap<>(mOffsets);
                mOffsets.clear();
                previous.forEach((index,y) -> {
                    if (index > 0) mOffsets.put(index - 1,y);
                });
            }
            mPosition = mHistory.size() - 1;
        }
        mTarget = -1;
        mUrl = url;
        if (mSecureOrigin != null && !mSecureOrigin.equals(WebViewPermissionRequests.secureOrigin(url))) clearSecurity();
        mObserver.onPrimaryNavigationFinished(new PrimaryPageNavigation(
                url, false, true, false, false, back, forward, nativePage));
        mObserver.onPageSecurityStateChanged();
    }

    private void finish(String url, boolean success) {
        if (success && (!url.equals(mUrl) || mTarget >= 0)) commit(url,mNative);
        mProgress = 1f;
        mTarget = -1;
        mPending = null;
        mLoaded = success && !mNative && web(url) && url.equals(mUrl);
        if (!mLoaded) clearSecurity();
        if (mHidden && mLoaded && mSuspendDelay > 0) {
            mHandler.removeCallbacks(mSuspend);
            mHandler.postDelayed(mSuspend,mSuspendDelay);
        }
        mObserver.onPageSecurityStateChanged();
        mObserver.onPageLoadProgressChanged(1f);
        if (success && web(url) && !mNative) {
            if (url.equals(mUrl)) {
                String site = WebViewPermissionRequests.httpOrigin(url,true);
                if (site != null) mSites.onPageVisited(url);
                refreshRenderingPreferences();
                refreshPageZoom();
                refreshSound();
                readAppearance(url);
                if (!mPrivate && mCapabilities.siteStorage() && mJavaScript.test(url)) {
                    long generation = mStorageGeneration;
                    evaluatePageScript(url,"""
                            (() => {
                                try { if (document.cookie) return true; } catch (_) {}
                                try { if (localStorage.length) return true; } catch (_) {}
                                try { if (sessionStorage.length) return true; } catch (_) {}
                                return false;
                            })()
                            """,value -> {
                        if ("true".equals(value)) EngineData.observe(mApp,mEngine,mProfile,url,generation);
                    });
                }
                restorePosition(url,mOffsets.getOrDefault(mPosition,0),mRestoreToken,0);
                queueSample();
                if (!mCapabilities.nativeForms() && mJavaScript.test(url)) {
                    WebViewSiteVideo.attach(this, url);
                }
                int doc = mDocument;
                if (trustedForm(url,doc)) {
                    mFill.onPageFinished(url);
                    mLogin.onPageFinished(url, () -> trustedForm(url,doc),
                            (script,reply) -> evaluatePageScript(url,script,reply));
                }
            }
        }
        if (success) mObserver.onPageLoadFinished(url);
        else mObserver.onPageLoadFailed(url);
        mObserver.onLoadStopped();
    }

    private PreparedPage prepared(NavigationRequest request, boolean hidden) {
        return new PreparedPage() {
            private int mWidth;
            private int mHeight;
            @Override public void setViewportSize(int width, int height) {
                if (width < 1 || height < 1 || width > 16384 || height > 16384) return;
                mWidth = width;
                mHeight = height;
            }
            @Override public void attach() {
                mHidden = hidden;
                mVisibility = hidden ? PageVisibility.HIDDEN : PageVisibility.VISIBLE;
                mVisibilityTime = android.os.SystemClock.elapsedRealtime();
                if (hidden) mHiddenSince = mVisibilityTime;
                if (mView == null) {
                    mViewport = new FrameLayout(mContext);
                    mView = new SurfaceView(mContext);
                    mViewport.addView(mView,ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT);
                    if (mWidth > 0 && mHeight > 0) {
                        mViewport.measure(View.MeasureSpec.makeMeasureSpec(mWidth,View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(mHeight,View.MeasureSpec.EXACTLY));
                        mViewport.layout(0,0,mWidth,mHeight);
                    }
                    observeDialogs(mContext);
                    mView.setFocusableInTouchMode(true);
                    mView.getHolder().addCallback(PluginPageSession.this);
                }
                mChanged.accept(mViewport);
                if (request != null) navigate(request);
            }
        };
    }

    @Override public PreparedPage prepareNewPage(boolean hidden, boolean initialize) {
        return prepared(null, hidden);
    }

    @Override public PageSessionFactory getPreviewTabFactory(PageLoadObserver owner) {
        if (mClosed || mTransferred || mObserver != owner || mUnhealthy) return null;
        return (context, changed, observer) -> {
            if (mClosed || mTransferred || mObserver != owner) throw new IllegalStateException();
            mTransferred = true;
            mChanged.accept(null);
            mChanged = changed;
            mObserver = observer;
            setWindowContext(context);
            mHandler.post(() -> {
                if (mClosed || !web(mUrl)) return;
                observer.onPrimaryNavigationFinished(new PrimaryPageNavigation(
                        mUrl, false, true, false, false, false, false));
                if (mTitle != null) observer.onPageTitleChanged(mUrl,mTitle);
            });
            return this;
        };
    }

    private static NavigationRequest request(String url) {
        return new NavigationRequest(url,0,0,null,null,true);
    }

    @Override public PreparedPage prepareRestoredPage(SavedPageState state, boolean hidden, boolean noRenderer) {
        return restored(state,hidden,null);
    }

    @Override public PreparedPage prepareRestoredPageForNavigation(
            SavedPageState state,boolean hidden,NavigationRequest replacement) {
        return restored(state,hidden,replacement);
    }

    private PreparedPage restored(SavedPageState state,boolean hidden,NavigationRequest replacement) {
        if (mPrivate || !(state instanceof WebViewPageStateCodec.PageState page)
                || !java.util.Objects.equals(page.profile,mProfile)) return null;
        NavigationRequest next = replacement != null ? replacement : page.pending;
        if (next == null && page.url != null) next = request(page.url);
        if (next == null || !canNavigate(next) || next.hasOpaqueInitiator
                || (replacement == null && next.hasPostData())) return null;
        var history = PortableHistory.read(page,value -> web(value) || mBrowser.test(value));
        PreparedPage view = prepared(next,hidden);
        if (history == null) return view;
        return new PreparedPage() {
            @Override public void setViewportSize(int width,int height) { view.setViewportSize(width,height); }
            @Override public void attach() {
                mHistory.clear();
                mHistory.addAll(history.snapshot().urls());
                mOffsets.clear();
                for (int i = 0; i < mHistory.size(); ++i) mOffsets.put(i,history.offset(i));
                mPosition = history.index();
                mTarget = replacement == null && page.pending == null ? mPosition : -1;
                mRestoring = true;
                view.attach();
            }
        };
    }

    @Override public boolean canNavigate(NavigationRequest request) {
        return ((!mNetworkBlocked && web(request.url)) || mBrowser.test(request.url))
                && (!request.hasPostData() || (mCapabilities.post()
                && web(request.url) && request.copyPostData().length < 256000))
                && (request.verbatimHeaders == null || request.verbatimHeaders.isEmpty());
    }

    @Override public void navigate(NavigationRequest request) {
        if (mClosed || !canNavigate(request)) return;
        if (mTarget >= 0 && (mTarget >= mHistory.size() || !request.url.equals(mHistory.get(mTarget))))
            mTarget = -1;
        if (mSuspended) {
            mSuspended = false;
            mNext = null;
            if (!request.url.equals(mUrl)) mTarget = -1;
        }
        if (mUnhealthy && mView != null) {
            mUnhealthy = false;
            mNotice = null;
            mView.setVisibility(View.VISIBLE);
            mChanged.accept(mViewport);
        }
        String url = request.url;
        boolean wasNative = mNative;
        mNative = mBrowser.test(url);
        start(url);
        if (mNative) {
            mNext = null;
            if (mView != null) mView.setVisibility(View.INVISIBLE);
            commit(url, true);
            finish(url, true);
            return;
        }
        mDesktop = supportsDesktopSite() && (mDefaultDesktop || mDesktopPolicy.test(url));
        mNext = request;
        if (!mBound && !wasNative && mView != null && mView.isAttachedToWindow()
                && mView.getHolder().getSurface().isValid()) bind();
        if (wasNative) {
            if (mView != null) mView.setVisibility(View.VISIBLE);
            mChanged.accept(null);
            mChanged.accept(mViewport);
            if (mView != null && mView.isAttachedToWindow()) {
                bind();
                attachSurface();
            }
        }
        flush();
    }

    private void flush() {
        if (mNext == null || !mReady || mNetworkBlocked) return;
        if (mPending == null) {
            start(mNext.url);
            if (mNext == null || !mReady || mClosed) return;
        }
        Bundle args = new Bundle();
        args.putString("value", mNext.url);
        if (!mCapabilities.nativeForms() && mProfile == null && mJavaScript.test(mNext.url)) {
            args.putString("autofill",WebViewAutofillInteraction.SCRIPT);
            args.putString("login",WebViewCredentialInteraction.FORM_SCRIPT);
        }
        putPolicies(args,mNext.url);
        args.putBoolean("desktop",mDesktop);
        mSubmitted = mNext.hasPostData();
        if (mSubmitted) args.putByteArray("post",mNext.copyPostData());
        mNext = null;
        send("load", args);
        if (mUrl == null && mCapabilities.earlyTimeout()) {
            mHandler.removeCallbacks(mTimeout);
            mHandler.postDelayed(mTimeout,45000);
        }
    }

    private void putPolicies(Bundle args,String url) {
        args.putBoolean("js",mJavaScript.test(url));
        args.putBoolean("safeBrowsing",mSafeBrowsing);
        args.putBoolean("thirdParty",!mPrivate && mThirdPartyCookies.test(url));
    }

    @Override public boolean supportsAutoDarkening() {
        return !mClosed && mScriptSupport && (mUrl == null || mJavaScript.test(mUrl));
    }

    @Override public void setAutoDarkeningPolicy(Predicate<String> policy) {
        mAutoDarkening = policy;
        refreshRenderingPreferences();
    }

    private void applyDarkening(String url,boolean enabled) {
        if (!mLoaded || !url.equals(mUrl) || !mScriptSupport || (!enabled && !mAppliedDarkening)) return;
        mAppliedDarkening = enabled;
        String id = org.json.JSONObject.quote(mDarkStyle);
        evaluatePageScript(url,String.format(java.util.Locale.ROOT,"""
                (() => {
                    const id = %s;
                    const previous = document.getElementById(id);
                    if (previous && previous.tagName === 'STYLE') previous.remove();
                    if (!%s || !document.documentElement || !document.body) return;
                    const root = getComputedStyle(document.documentElement);
                    const body = getComputedStyle(document.body);
                    const background = body.backgroundColor === 'rgba(0, 0, 0, 0)'
                        ? root.backgroundColor : body.backgroundColor;
                    const color = background.match(/[0-9.]+/g);
                    if (color && color.length >= 3 && (color.length === 3 || Number(color[3]) > 0)
                            && 0.2126 * color[0] + 0.7152 * color[1] + 0.0722 * color[2] < 120) return;
                    if (root.colorScheme === 'dark' || body.colorScheme === 'dark') return;
                    const style = document.createElement('style');
                    style.id = id;
                    style.textContent = 'html{background-color:white;filter:invert(0.92) hue-rotate(180deg)!important}'
                        + 'img,video,canvas,iframe,svg image,picture>source,object,embed{filter:invert(1) hue-rotate(180deg)!important}';
                    (document.head || document.documentElement).appendChild(style);
                })()
                """,id,enabled),ignored -> {});
    }

    @Override public void setSafeBrowsingEnabled(boolean enabled) {
        mSafeBrowsing = enabled;
        refreshRenderingPreferences();
    }
    @Override public void setThirdPartyCookiePolicy(Predicate<String> policy) {
        mThirdPartyCookies = policy;
        refreshRenderingPreferences();
    }
    @Override public void refreshRenderingPreferences() {
        String url = mPending == null ? mUrl : mPending;
        if (!mReady || mNative || !web(url)) return;
        var data = new Bundle();
        putPolicies(data,url);
        applyDarkening(url,data.getBoolean("js") && mAutoDarkening.test(url));
        send("policies",data);
        if (!data.getBoolean("js")) {
            mLogin.invalidate();
            mFill.invalidate();
        }
    }

    @Override public void setBrowserPageResolver(Predicate<String> resolver, Predicate<String> ntp) { mBrowser = resolver; }
    @Override public void setBrowserPageTitle(String url, String title) { if (mNative) mTitle = title; }
    @Override public String getBrowserPageValue(String key) { return mValues.get(key); }
    @Override public void setBrowserPageValue(String key,String value) { mValues.put(key,value); }
    @Override public void setPageContentPolicy(Predicate<String> scripts, Predicate<String> popups) {
        mJavaScript = scripts;
        mPopups = popups;
        refreshRenderingPreferences();
    }
    @Override public void setDesktopSitePolicy(Predicate<String> policy) { mDesktopPolicy = policy; }
    @Override public boolean supportsDesktopSite() { return mScriptSupport; }
    @Override public boolean isUsingDesktopUserAgent() { return mDesktop; }
    @Override public void setUseDesktopUserAgent(boolean enabled, boolean reload) {
        mDesktop = enabled;
        Bundle args = new Bundle();
        args.putBoolean("desktop",enabled);
        send("desktop",args);
        if (reload) reload(false);
    }

    @Override public boolean canSaveOfflinePage() {
        return !mPrivate && canReadDocument();
    }

    @Override public void saveOfflinePage(java.io.File archive, String expected, Consumer<Boolean> done) {
        if (!canSaveOfflinePage() || !mUrl.equals(expected)) {
            done.accept(false);
            return;
        }
        PluginDocument.readDocument(this, expected, PluginDocument.ARCHIVE, PluginDocument.LIMIT, html -> {
            if (html == null) done.accept(false);
            else PluginDocument.save(archive,expected,html,mHandler,done);
        });
    }

    @Override public OfflineArchiveView createOfflineArchiveView(
            Context context, Uri uri, Consumer<String> openLink, Runnable onLoadFailed) {
        if (mClosed) return null;
        return new WebViewOfflineArchive(context,uri,openLink,onLoadFailed);
    }

    private boolean canReadDocument() {
        return mLoaded && mScriptSupport && mReady && mPending == null && interactive()
                && mJavaScript.test(mUrl) && !mCertificateError
                && mThreat == ConnectionMaliciousContentStatus.NONE;
    }

    @Override public boolean canPrintPage() {
        return canReadDocument() && !mPrintPending && mPrint == null;
    }

    @Override public boolean printPage(String name, Predicate<android.print.PrintDocumentAdapter> submit) {
        if (!canPrintPage()) return false;
        int document = mDocument;
        String url = mUrl;
        mPrintPending = true;
        PluginDocument.readDocument(this, url, PluginDocument.SNAPSHOT, PluginDocument.LIMIT, html -> {
            mPrintPending = false;
            if (!canPrintPage() || document != mDocument || !url.equals(mUrl)) return;
            if (html == null) {
                PluginDocument.showError(mContext);
                return;
            }
            mPrint = new PluginDocument(mContext, () -> mPrint = null);
            mPrint.start(html, name, adapter -> document == mDocument && interactive()
                    && url.equals(mUrl) && submit.test(adapter));
        });
        return true;
    }

    @Override public void evaluateReaderScript(String expected, String script, Consumer<String> result) {
        PluginDocument.readDocument(this, expected, "(() => {const article = " + script
                + "\n;return article ? JSON.stringify(article) : null})()", 2_000_000, result);
    }

    @Override public void evaluatePageScript(String expected, String script, Consumer<String> result) {
        if (mReaderShown || mNative || mPending != null || !expected.equals(mUrl) || !mReady || script.length() > 196608 || !mScriptSupport) {
            result.accept(null);
            return;
        }
        Bundle args = new Bundle();
        args.putString("url", expected);
        args.putString("value",script);
        args.putInt("id",++mScriptsSent);
        String key = "script" + mScriptsSent;
        int document = mDocument;
        mScripts.put(key,value -> result.accept(document == mDocument && expected.equals(mUrl)
                && !mClosed && mPending == null && !mReaderShown ? value : null));
        send("script",args);
        mHandler.postDelayed(() -> {
            var pending = mScripts.remove(key);
            if (pending != null) pending.accept(null);
        },5000);
    }

    @Override public boolean supportsFindInPage() { return mScriptSupport; }
    @Override public FindSession openFindSession() {
        return new FindSession() {
            private String mLast = "";
            @Override public void startFinding(String text,boolean forward) {
                mLast = text;
                Bundle args = new Bundle();
                args.putString("value",text);
                args.putBoolean("forward",forward);
                send("find",args);
            }
            @Override public void stopFinding(boolean clear) { startFinding("",true); }
            @Override public String getPreviousFindText() { return mLast; }
            @Override public void destroy() { stopFinding(true); }
        };
    }

    private static final class Pending implements DeferredNavigation {
        final NavigationRequest request;
        boolean discarded;
        Pending(NavigationRequest value) { request = value; }
        @Override public String url() { return request.url; }
        @Override public void discard() { discarded = true; }
    }
    @Override public DeferredNavigation deferNavigation(NavigationRequest r) { return new Pending(r); }
    @Override public boolean loadRestoreFallback(String url) {
        if (!canNavigate(request(url))) return false;
        navigate(request(url));
        return true;
    }
    @Override public void setVisibility(PageVisibility visibility) {
        if (mVisibility != visibility) mVisibilityTime = android.os.SystemClock.elapsedRealtime();
        mVisibility = visibility;
        mHandler.removeCallbacks(mSuspend);
        if (visibility != PageVisibility.VISIBLE && !mHidden) {
            mHiddenSince = android.os.SystemClock.elapsedRealtime();
            samplePosition();
        }
        mHidden = visibility != PageVisibility.VISIBLE;
        if (mHidden && mSuspendDelay > 0) mHandler.postDelayed(mSuspend,mSuspendDelay);
        if (!mHidden && mSuspended && mView != null && mView.isAttachedToWindow()) bind();
        if (mHidden) {
            mLastTouch = -1;
            completeAuth(mAuthId,new Bundle(),true);
            exitPageFullscreen();
            reserveMessageSpace(null);
            mFill.invalidate();
            mLogin.invalidate();
        }
        if (mReaderShown) {
            if (mHidden) mReader.getView().onPause();
            else mReader.getView().onResume();
        }
        setEngineActive(!mHidden && !mReaderShown);
    }
    @Override public boolean usesViewDrivenBrowserControls() { return true; }
    @Override public boolean hasHostWindow() { return mWindow && mView != null; }
    @Override public boolean detachFromHostWindow() { mWindow = false; return true; }
    @Override public void finishReparenting() { mWindow = true; }
    @Override public void setWindowContext(Context context) {
        mContext = context;
        if (mView != null) observeDialogs(context);
        if (mReader != null) mReader.reparent(context);
    }
    @Override public View getSurface() { return mReaderShown ? mReader.getView() : mNotice != null ? mNotice : mViewport; }
    @Override public boolean hasPage() { return mView != null; }
    @Override public String getPageTitle() { return mTitle; }
    @Override public String getLastCommittedPageUrl() { return mUrl; }
    @Override public boolean hasCommittedCertificateError() { return mCertificateError; }
    @Override public int getSecurityLevel() {
        if (mCertificateError || mThreat != ConnectionMaliciousContentStatus.NONE)
            return ConnectionSecurityLevel.DANGEROUS;
        if (mLoaded && mPending == null && mSecureOrigin != null && mSecureOrigin.startsWith("https://")
                && mSecureOrigin.equals(WebViewPermissionRequests.secureOrigin(mUrl))) {
            return ConnectionSecurityLevel.SECURE;
        }
        return ConnectionSecurityLevel.NONE;
    }
    @Override public int getMaliciousContentStatus() { return mThreat; }
    @Override public boolean isHttpsOnlyModeUpgraded() { return false; }
    private void clearSecurity() {
        mSecureOrigin = null;
        mCertificates = null;
    }

    private void readCertificates(String url, Bundle data) {
        if (!web(url) || !url.startsWith("https://")) return;
        String source = WebViewPermissionRequests.secureOrigin(url);
        if (source == null || (mPending == null && (!mLoaded
                || !source.equals(WebViewPermissionRequests.secureOrigin(mUrl))))) return;
        int count = data.getInt("count");
        if (count < 1 || count > 12) return;
        byte[][] chain = new byte[count][];
        int size = 0;
        try {
            var factory = java.security.cert.CertificateFactory.getInstance("X.509");
            for (int i = 0; i < count; i++) {
                byte[] der = data.getByteArray("der" + i);
                if (der == null || der.length == 0 || (size += der.length) > 65536) return;
                var stream = new java.io.ByteArrayInputStream(der);
                chain[i] = factory.generateCertificate(stream).getEncoded();
                if (stream.available() != 0) return;
            }
        } catch (java.security.cert.CertificateException error) {
            return;
        }
        mSecureOrigin = source;
        mCertificates = chain;
        mObserver.onPageSecurityStateChanged();
    }

    @Override public byte[][] getPageCertificateChain() {
        if (mCertificates == null || getSecurityLevel() != ConnectionSecurityLevel.SECURE) return null;
        byte[][] copy = new byte[mCertificates.length][];
        for (int i = 0; i < copy.length; i++) copy[i] = mCertificates[i].clone();
        return copy;
    }
    @Override public SavedPageState capturePageState(DeferredNavigation nav) {
        if (mPrivate) return null;
        var list = new org.json.JSONArray();
        list.put(mPosition);
        for (String url : mHistory) list.put(url);
        Bundle history = new Bundle();
        history.putByteArray("urls",list.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var offsets = java.nio.ByteBuffer.allocate(mHistory.size() * 4);
        for (int i = 0; i < mHistory.size(); ++i) offsets.putInt(mOffsets.getOrDefault(i,0));
        history.putByteArray("offsets",offsets.array());
        NavigationRequest next = nav instanceof Pending pending ? pending.request : mNext;
        if (next != null && next.hasPostData()) next = null;
        return WebViewPageStateCodec.capture(EngineRegistry.packageName(mEngine),mProfile,mUrl,mTitle,history,
                next, Map.of(),next == null ? mOffsets.getOrDefault(mPosition,0) : 0);
    }
    @Override public SavedPageState createUrlRestoreState(String url) {
        if (mPrivate) return null;
        return WebViewPageStateCodec.capture(EngineRegistry.packageName(mEngine),mProfile,url,null,
                new Bundle(),null,Map.of());
    }
    @Override public SavedPageState appendPendingNavigation(SavedPageState state, DeferredNavigation nav, String title) {
        return !mPrivate && state instanceof WebViewPageStateCodec.PageState page && nav instanceof Pending pending
                && java.util.Objects.equals(page.profile,mProfile) && !pending.request.hasPostData()
                ? page.withPending(pending.request,title) : null;
    }
    @Override public void loadPendingNavigation(DeferredNavigation nav) {
        if (nav instanceof Pending pending && !pending.discarded) navigate(pending.request);
    }
    @Override public int getPageThemeColorForPersistence() { return mThemeColor; }
    @Override public PageHistory getNavigationHistory() { return new PageHistory(mPosition,mHistory); }
    @Override public String getPreviousNavigationUrl() { return canGoBack() ? mHistory.get(mPosition-1) : null; }
    @Override public void copyNavigationHistoryFrom(PageSession source) {
        if (source == this || mPrivate) return;
        if (!(source.capturePageState(null) instanceof WebViewPageStateCodec.PageState state)
                || !java.util.Objects.equals(state.profile,mProfile)) return;
        var history = PortableHistory.read(state,value -> web(value) || mBrowser.test(value));
        if (history == null) return;
        mHistory.clear();
        mHistory.addAll(history.snapshot().urls());
        mOffsets.clear();
        for (int i = 0; i < mHistory.size(); ++i) mOffsets.put(i,history.offset(i));
        mPosition = history.index();
        mRestoring = true;
    }
    @Override public boolean hasPendingNonNtpNavigation() { return mNext != null; }
    @Override public void goToNavigationIndex(int index) {
        if (index < 0 || index >= mHistory.size() || index == mPosition) return;
        samplePosition();
        mTarget = index;
        String url = mHistory.get(index);
        if (!mRestoring && !mNative && web(url) && Math.abs(index - mPosition) == 1 && mReady) {
            send(index < mPosition ? "back" : "forward",new Bundle());
        } else {
            mRestoring = true;
            navigate(request(url));
        }
    }
    @Override public PageUnloadRequest getBeforeUnloadRequest() { return null; }
    @Override public boolean needsReload() { return mNeedsReload; }
    @Override public void markNeedsReload() { mNeedsReload = true; }
    @Override public void loadIfNecessary() {
        if (mSuspended && !mHidden && mView != null && mView.isAttachedToWindow()) bind();
        if (mNeedsReload && mUrl != null) {
            mNeedsReload = false;
            if (mView == null) prepared(null,mHidden).attach();
            mTarget = mPosition;
            loadRestoreFallback(mUrl);
        }
    }
    @Override public void discard(Runnable done) {
        if (mDialogs != null) mDialogs.removeObserver(mLayerObserver);
        mDialogs = null;
        if (mView != null) mView.getHolder().removeCallback(this);
        mSuspended = false;
        mNext = null;
        mPending = null;
        disconnect();
        mChanged.accept(null);
        mNotice = null;
        mViewport = null;
        mView = null;
        mRestoring = true;
        mNeedsReload = true;
        done.run();
    }
    @Override public void reload(boolean bypass) {
        closeReader(true);
        if (mUnhealthy && web(mUrl)) {
            mTarget = mPosition;
            navigate(request(mUrl));
        } else if (mNative && mUrl != null) navigate(request(mUrl));
        else {
            Bundle data = new Bundle();
            data.putBoolean("bypassCache", bypass || WebViewSiteVideo.refreshPlayer(mUrl));
            send("reload",data);
        }
    }
    @Override public void stopLoading() { mHandler.removeCallbacks(mTimeout); mNext = null; send("stop",new Bundle()); }
    @Override public float getLoadProgress() { return mProgress; }
    @Override public boolean canGoBack() { return mReaderShown || mPosition > 0; }
    @Override public boolean canGoForward() { return !mReaderShown && mPosition >= 0 && mPosition + 1 < mHistory.size(); }
    @Override public void goBack() { if (mReaderShown) closeReader(true); else goToNavigationIndex(mPosition-1); }
    @Override public void goForward() { goToNavigationIndex(mPosition+1); }
    @Override public void close() {
        if (mClosed) return;
        mClosed = true;
        mExternal = request -> false;
        mSites.removeSoundObserver(mSoundChanged);
        if (mPrint != null) mPrint.onFinish();
        if (mDialogs != null) mDialogs.removeObserver(mLayerObserver);
        mDialogs = null;
        disconnect();
        mHandler.removeCallbacksAndMessages(null);
        mScripts.clear();
        if (mView != null) mView.getHolder().removeCallback(this);
        mNotice = null;
        mViewport = null;
        mView = null;
        mReleased.run();
    }
}

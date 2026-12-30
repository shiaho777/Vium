package org.chromium.chrome.browser.engine.webview;

import android.content.Context;
import android.net.Uri;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;

import androidx.annotation.OptIn;
import androidx.webkit.PrefetchException;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebStorageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import androidx.webkit.WebViewOutcomeReceiver;

import org.chromium.base.Log;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PageLoadObserver;
import org.chromium.chrome.browser.engine.PageSession;
import org.chromium.chrome.browser.engine.PageSessionFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

@NullMarked
public final class WebViewProfileSessions {
    private static final String TAG = "ViumWebViewProfiles";
    private static final String PRIVATE_PROFILE_PREFIX = "vium-private-";
    private static final String REGULAR_PROFILE_PREFIX = "vium-regular-";
    private static final String BOOT_PREFS = "vium_webview_cookie_cleanup";
    private static final String DEFAULT_PROFILE_BOOT = "default_profile_boot";
    private static final String NAMED_PROFILES_BOOT = "named_profiles_boot";
    private static @Nullable WebViewProfileSessions sInstance;

    private final Context mApplicationContext;
    private final Map<PrivateProfileKey, PrivateProfile> mPrivateProfiles = new HashMap<>();
    private final Map<@Nullable String, WebViewSitePermissions> mRegularProfiles = new HashMap<>();
    private final Map<@Nullable String, WebViewSiteData> mSiteData = new HashMap<>();
    private final Map<WebViewPageSession, Boolean> mPageSessions = new WeakHashMap<>();
    private final Map<PluginPageSession,Boolean> mPlugins = new WeakHashMap<>();
    private boolean mBlockRegularNetwork;
    private boolean mBlockPrivateNetwork;
    private boolean mSessionCookieCleanupPending;

    private record PrivateProfileKey(@Nullable String regularId, String offTheRecordId) {}

    static WebViewProfileSessions getInstance(Context context) {
        checkMainThread();
        if (sInstance == null) {
            sInstance = new WebViewProfileSessions(context.getApplicationContext());
        }
        return sInstance;
    }

    @SuppressWarnings("deprecation")
    private WebViewProfileSessions(Context applicationContext) {
        mApplicationContext = applicationContext;
        applicationContext.registerComponentCallbacks(new android.content.ComponentCallbacks2() {
            @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {}
            @Override public void onLowMemory() { trimPlugins(); }
            @Override public void onTrimMemory(int level) {
                if (level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_BACKGROUND) trimPlugins();
            }
        });
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            var store = ProfileStore.getInstance();
            for (String name : store.getAllProfileNames()) {
                if (name.startsWith(PRIVATE_PROFILE_PREFIX)) store.deleteProfile(name);
            }
        }
    }

    static void registerPageSession(WebViewPageSession session, boolean offTheRecord) {
        var profiles = sInstance;
        if (profiles == null) return;
        checkMainThread();
        profiles.mPageSessions.put(session, offTheRecord);
        session.setNetworkBlocked(
                offTheRecord ? profiles.mBlockPrivateNetwork : profiles.mBlockRegularNetwork);
    }

    private void trimPlugins() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            new android.os.Handler(Looper.getMainLooper()).post(this::trimPlugins);
            return;
        }
        for (var session : new java.util.ArrayList<>(mPlugins.keySet())) session.trimMemory();
    }

    List<PluginPageSession> regularPlugins(String id) {
        checkMainThread();
        var pages = new ArrayList<PluginPageSession>();
        new HashMap<>(mPlugins).forEach((page,privateMode) -> {
            if (!privateMode && id.equals(page.engineId())) pages.add(page);
        });
        return pages;
    }

    static void registerPlugin(PluginPageSession session,boolean offTheRecord) {
        var profiles = sInstance;
        if (profiles == null) return;
        checkMainThread();
        profiles.mPlugins.put(session,offTheRecord);
        session.setNetworkBlocked(offTheRecord ? profiles.mBlockPrivateNetwork : profiles.mBlockRegularNetwork);
    }

    void setNetworkRestrictions(boolean blockRegular, boolean blockPrivate) {
        checkMainThread();
        if (mBlockRegularNetwork == blockRegular && mBlockPrivateNetwork == blockPrivate) return;
        mBlockRegularNetwork = blockRegular;
        mBlockPrivateNetwork = blockPrivate;
        new HashMap<>(mPlugins).forEach((session,privateMode) ->
                session.setNetworkBlocked(privateMode ? blockPrivate : blockRegular));
        new HashMap<>(mPageSessions)
                .forEach(
                        (session, offTheRecord) ->
                                session.setNetworkBlocked(offTheRecord ? blockPrivate : blockRegular));
    }

    private @Nullable Profile speculationProfile(@Nullable String regularId, String feature) {
        checkMainThread();
        if (mBlockRegularNetwork
                || !WebViewFeature.isFeatureSupported(feature)
                || !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            return null;
        }
        var store = ProfileStore.getInstance();
        String name = getRegularProfileName(regularId);
        return name == null
                ? store.getProfile(Profile.DEFAULT_PROFILE_NAME)
                : store.getOrCreateProfile(name);
    }

    @OptIn(markerClass = Profile.ExperimentalPreconnect.class)
    void prepareProfilePreconnect(@Nullable String regularId) {
        speculationProfile(regularId, WebViewFeature.PRECONNECT);
    }

    @OptIn(markerClass = Profile.ExperimentalPreconnect.class)
    boolean preconnect(@Nullable String regularId, String url) {
        if (!EngineRegistry.SYSTEM.equals(EngineRegistry.forUrl(mApplicationContext,url))) return false;
        Uri uri = parseSpeculativeUrl(url);
        if (uri == null) return false;
        var profile = speculationProfile(regularId, WebViewFeature.PRECONNECT);
        if (profile == null) return false;
        String origin =
                new Uri.Builder()
                        .scheme(uri.getScheme())
                        .encodedAuthority(uri.getEncodedAuthority())
                        .build()
                        .toString();
        try {
            profile.preconnect(origin);
            return true;
        } catch (IllegalArgumentException | UnsupportedOperationException failure) {
            Log.w(TAG, "Could not start WebView preconnect", failure);
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    @OptIn(markerClass = Profile.ExperimentalUrlPrefetch.class)
    boolean prefetch(@Nullable String regularId, String url) {
        if (!EngineRegistry.SYSTEM.equals(EngineRegistry.forUrl(mApplicationContext,url))) return false;
        Uri uri = parseSpeculativeUrl(url);
        if (uri == null || !"https".equals(uri.getScheme())) return false;
        var profile = speculationProfile(regularId, WebViewFeature.PROFILE_URL_PREFETCH);
        if (profile == null) return false;
        try {
            profile.prefetchUrlAsync(
                    uri.buildUpon().fragment(null).build().toString(),
                    null,
                    null,
                    new WebViewOutcomeReceiver<@Nullable Void, PrefetchException>() {
                        @Override
                        public void onResult(@Nullable Void result) {}

                        @Override
                        public void onError(PrefetchException failure) {
                            Log.w(TAG, "WebView prefetch failed", failure);
                        }
                    });
            return true;
        } catch (IllegalArgumentException | UnsupportedOperationException failure) {
            Log.w(TAG, "Could not start WebView prefetch", failure);
            return false;
        }
    }

    private static @Nullable Uri parseSpeculativeUrl(String url) {
        Uri uri = Uri.parse(url).normalizeScheme();
        String scheme = uri.getScheme();
        String host = uri.getHost();
        return ("http".equals(scheme) || "https".equals(scheme))
                        && host != null
                        && !host.isEmpty()
                        && uri.getUserInfo() == null
                ? uri
                : null;
    }

    PageSessionFactory getPageSessionFactory(
            @Nullable String regularId, @Nullable String offTheRecordId) {
        checkMainThread();
        if (offTheRecordId != null) {
            return privateFactory(new PrivateProfileKey(regularId,offTheRecordId),null);
        }
        return regularFactory(regularId,null);
    }

    private String privateEngine(@Nullable String url) {
        if (android.os.Build.VERSION.SDK_INT < 30) return EngineRegistry.SYSTEM;
        String id = EngineRegistry.forUrl(mApplicationContext,url);
        if (EngineRegistry.SYSTEM.equals(id)) return id;
        var installed = EngineRegistry.installed(mApplicationContext,id);
        return EngineRegistry.capabilities(installed,id).privateMode() ? id : EngineRegistry.SYSTEM;
    }

    private PageSessionFactory privateFactory(PrivateProfileKey key,@Nullable String url) {
        return new PageSessionFactory() {
            @Override public PageSessionFactory forUrl(@Nullable String target) {
                return privateFactory(key,target);
            }

            @Override public boolean routesStartPage() { return true; }

            @Override public @Nullable PageSessionFactory redirectFromStartPage(PageSession current,String target) {
                String previous = current instanceof PluginPageSession plugin
                        ? plugin.engineId() : EngineRegistry.SYSTEM;
                return previous.equals(privateEngine(target)) ? null : forUrl(target);
            }

            @Override public PageSession create(Context context,
                    Consumer<@Nullable View> surfaceChanged,PageLoadObserver observer) {
                checkMainThread();
                if (!supportsPrivateProfiles()) {
                    throw new UnsupportedOperationException(
                            "This WebView provider cannot isolate private browsing");
                }
                return mPrivateProfiles.computeIfAbsent(key,PrivateProfile::new)
                        .createSelected(context,surfaceChanged,observer,privateEngine(url));
            }
        };
    }

    private PageSessionFactory regularFactory(@Nullable String regularId, @Nullable String url) {
        String name = getRegularProfileName(regularId);
        return new PageSessionFactory() {
            @Override public PageSessionFactory forUrl(@Nullable String target) {
                return regularFactory(regularId,target);
            }

            @Override public boolean routesStartPage() { return regularId == null; }

            @Override public @Nullable PageSessionFactory redirectFromStartPage(PageSession current, String target) {
                if (regularId != null || android.os.Build.VERSION.SDK_INT < 30) return null;
                String previous = current instanceof PluginPageSession plugin
                        ? plugin.engineId() : EngineRegistry.SYSTEM;
                return previous.equals(EngineRegistry.forUrl(mApplicationContext,target)) ? null : forUrl(target);
            }

            @Override public PageSession create(Context context,
                    Consumer<@Nullable View> surfaceChanged, PageLoadObserver observer) {
                checkMainThread();
                var permissions = getRegularSitePermissions(name);
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    String id = EngineRegistry.forUrl(context,url);
                    if (!EngineRegistry.SYSTEM.equals(id) && (name == null ||
                            EngineRegistry.capabilities(EngineRegistry.installed(context,id),id).isolatedProfiles())) {
                        return new PluginPageSession(context,id,surfaceChanged,observer,permissions,name,false,() -> {},this,() -> {});
                    }
                }
                return new WebViewPageSession(context,name,surfaceChanged,observer,permissions);
            }
        };
    }

    static @Nullable String getRegularProfileName(@Nullable String regularId) {
        return regularId == null
                ? null
                : REGULAR_PROFILE_PREFIX
                        + UUID.nameUUIDFromBytes(regularId.getBytes(StandardCharsets.UTF_8));
    }

    private @Nullable PrivateProfile getPrivateProfile(
            @Nullable String regularId, String offTheRecordId) {
        return mPrivateProfiles.get(new PrivateProfileKey(regularId, offTheRecordId));
    }

    public static void clearSiteSettings(
            Context context,
            @Nullable String regularId,
            @Nullable String offTheRecordId,
            long beginInclusiveMillis,
            long endExclusiveMillis) {
        var permissions = getInstance(context).getSitePermissions(regularId, offTheRecordId);
        if (permissions != null) {
            permissions.clearBetween(beginInclusiveMillis, endExclusiveMillis);
        }
    }

    public static int countSiteSettings(
            Context context,
            @Nullable String regularId,
            @Nullable String offTheRecordId,
            long beginInclusiveMillis,
            long endExclusiveMillis) {
        var permissions = getInstance(context).getSitePermissions(regularId, offTheRecordId);
        return permissions == null
                ? 0
                : permissions.countSitesBetween(beginInclusiveMillis, endExclusiveMillis);
    }

    @Nullable WebViewSitePermissions getSitePermissions(
            @Nullable String regularId, @Nullable String offTheRecordId) {
        if (offTheRecordId != null) {
            var profile = getPrivateProfile(regularId, offTheRecordId);
            return profile == null ? null : profile.mPermissions;
        }
        return getRegularSitePermissions(getRegularProfileName(regularId));
    }

    private WebViewSitePermissions getRegularSitePermissions(@Nullable String name) {
        return mRegularProfiles.computeIfAbsent(
                name, key -> WebViewSitePermissions.persistent(mApplicationContext, key));
    }

    private @Nullable String getStorageProfileName(
            @Nullable String regularId, @Nullable String offTheRecordId) {
        if (offTheRecordId == null) return getRegularProfileName(regularId);
        var profile = getPrivateProfile(regularId, offTheRecordId);
        return profile == null ? null : profile.mName;
    }

    private @Nullable WebStorage getStorage(
            @Nullable String regularId, @Nullable String offTheRecordId) {
        String name = getStorageProfileName(regularId, offTheRecordId);
        if (name == null) return offTheRecordId == null && regularId == null
                ? WebStorage.getInstance() : null;
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return null;
        var store = ProfileStore.getInstance();
        if (!store.getAllProfileNames().contains(name)) return null;
        var profile = store.getProfile(name);
        return profile == null ? null : profile.getWebStorage();
    }

    WebViewSiteData getSiteData(@Nullable String name, boolean offTheRecord) {
        return mSiteData.computeIfAbsent(name,
                key -> new WebViewSiteData(mApplicationContext, key, offTheRecord));
    }

    public record SiteDataEntry(String origin, long knownStorageBytes) {}

    public static boolean supportsPrivateProfiles() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
    }

    public static boolean supportsSiteDataDeletion() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA);
    }

    public static void getSiteData(
            Context context, @Nullable String regularId, @Nullable String offTheRecordId,
            Consumer<List<SiteDataEntry>> callback) {
        var sessions = getInstance(context);
        String name = sessions.getStorageProfileName(regularId, offTheRecordId);
        if (name == null && (regularId != null || offTheRecordId != null)) {
            callback.accept(List.of());
            return;
        }
        sessions.getSiteData(name, offTheRecordId != null).getEntries(
                sessions.getStorage(regularId, offTheRecordId), entries -> {
                    var result = new ArrayList<SiteDataEntry>(entries.size());
                    for (var entry : entries) {
                        result.add(new SiteDataEntry(entry.origin(), entry.knownStorageBytes()));
                    }
                    if (offTheRecordId == null) {
                        var seen = new java.util.HashSet<String>();
                        for (var entry : result) seen.add(entry.origin());
                        var queries = new ArrayList<Consumer<Consumer<Boolean>>>();
                        for (String id : EngineRegistry.IDS) {
                            queries.add(next -> EngineData.query(context,id,name == null ? "" : name,origins -> {
                                for (String origin : origins)
                                    if (seen.add(origin)) result.add(new SiteDataEntry(origin,0));
                                next.accept(true);
                            }));
                        }
                        EngineData.runAll(queries,ignored -> callback.accept(result));
                        return;
                    }
                    callback.accept(result);
                });
    }

    private static void clearProfileCache(Context context, @Nullable String name) {
        WebView cleanup = new WebView(context.getApplicationContext());
        try {
            if (name != null) WebViewCompat.setProfile(cleanup, name);
            cleanup.clearCache(true);
        } finally {
            cleanup.destroy();
        }
    }

    public static boolean clearProfileData(
            Context context, @Nullable String regularId, @Nullable String offTheRecordId,
            boolean siteData, boolean cache, Runnable onComplete) {
        if (!siteData && !cache) return false;
        if (siteData && cache && supportsSiteDataDeletion()) {
            return clearBrowsingData(context, regularId, offTheRecordId, null, onComplete);
        }
        if ((regularId != null || offTheRecordId != null) && !supportsPrivateProfiles()) return false;
        var sessions = getInstance(context);
        String name = sessions.getStorageProfileName(regularId, offTheRecordId);
        if (name == null && offTheRecordId != null) return false;
        WebStorage storage = sessions.getStorage(regularId, offTheRecordId);
        if (storage == null) {
            context.getMainExecutor().execute(onComplete);
            return true;
        }
        var data = sessions.getSiteData(name, offTheRecordId != null);
        if (siteData) data.beginClearing();
        try {
            if (cache) clearProfileCache(context, name);
            if (siteData) {
                CookieManager cookies;
                if (name == null) {
                    cookies = CookieManager.getInstance();
                } else {
                    var profile = ProfileStore.getInstance().getProfile(name);
                    if (profile == null) {
                        data.completeClearing(null, false);
                        return false;
                    }
                    cookies = profile.getCookieManager();
                }
                storage.deleteAllData();
                cookies.removeAllCookies(removed -> {
                    data.completeClearing(null, true);
                    onComplete.run();
                });
            } else {
                context.getMainExecutor().execute(onComplete);
            }
        } catch (RuntimeException failure) {
            if (siteData) data.completeClearing(null, false);
            Log.w(TAG, "Could not clear WebView profile data", failure);
            return false;
        }
        return true;
    }

    public static boolean clearSiteData(
            Context context, @Nullable String regularId, @Nullable String offTheRecordId,
            String host, Runnable onComplete) {
        return clearBrowsingData(context, regularId, offTheRecordId, host, onComplete);
    }

    private static boolean clearBrowsingData(
            Context context, @Nullable String regularId, @Nullable String offTheRecordId,
            @Nullable String host, Runnable onComplete) {
        if (!supportsSiteDataDeletion()
                || ((regularId != null || offTheRecordId != null)
                        && !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))) {
            return false;
        }
        var sessions = getInstance(context);
        String name = sessions.getStorageProfileName(regularId, offTheRecordId);
        WebStorage storage = sessions.getStorage(regularId, offTheRecordId);
        if (storage == null) {
            context.getMainExecutor().execute(onComplete);
            return true;
        }
        var siteData = sessions.getSiteData(name, offTheRecordId != null);
        siteData.beginClearing();
        try {
            if (host == null) {
                WebStorageCompat.deleteBrowsingData(storage, () -> {
                    siteData.completeClearing(null, true);
                    onComplete.run();
                });
            } else {
                String[] deletedSite = {host};
                deletedSite[0] = WebStorageCompat.deleteBrowsingDataForSite(storage, host,
                        () -> context.getMainExecutor().execute(() -> {
                            siteData.completeClearing(deletedSite[0], true);
                            onComplete.run();
                        }));
            }
        } catch (RuntimeException failure) {
            siteData.completeClearing(host, false);
            Log.w(TAG, "Could not clear WebView site data", failure);
            return false;
        }
        return true;
    }

    void flushRegularCookies(Executor executor, @Nullable Runnable onComplete) {
        checkMainThread();
        var cookieManagers = new ArrayList<CookieManager>();
        if (mRegularProfiles.containsKey(null)) cookieManagers.add(CookieManager.getInstance());
        if (!mRegularProfiles.isEmpty()
                && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            var store = ProfileStore.getInstance();
            for (String name : store.getAllProfileNames()) {
                if (!mRegularProfiles.containsKey(name)) continue;
                var profile = store.getProfile(name);
                if (profile != null) cookieManagers.add(profile.getCookieManager());
            }
        }
        if (cookieManagers.isEmpty()) {
            if (onComplete != null) onComplete.run();
            return;
        }
        executor.execute(
                () -> {
                    for (CookieManager cookies : cookieManagers) {
                        try {
                            cookies.flush();
                        } catch (RuntimeException failure) {
                            Log.w(TAG, "Could not flush profile cookies", failure);
                        }
                    }
                    if (onComplete != null) {
                        mApplicationContext.getMainExecutor().execute(onComplete);
                    }
                });
    }

    void clearSessionCookiesAfterDeviceReboot(Executor executor) {
        checkMainThread();
        if (mSessionCookieCleanupPending) return;

        int bootCount =
                Settings.Global.getInt(
                        mApplicationContext.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (bootCount < 0) return;
        var preferences =
                mApplicationContext.getSharedPreferences(BOOT_PREFS, Context.MODE_PRIVATE);
        int previousDefaultBoot = preferences.getInt(DEFAULT_PROFILE_BOOT, -1);
        int previousNamedBoot = preferences.getInt(NAMED_PROFILES_BOOT, -1);
        boolean clearDefault = previousDefaultBoot != bootCount;
        boolean clearNamed =
                previousNamedBoot != bootCount
                        && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        if (!clearDefault && !clearNamed) return;

        var cookieManagers = new ArrayList<CookieManager>();
        if (clearDefault) cookieManagers.add(CookieManager.getInstance());
        if (clearNamed) {
            var store = ProfileStore.getInstance();
            for (String name : store.getAllProfileNames()) {
                if (!name.startsWith(REGULAR_PROFILE_PREFIX)) continue;
                var profile = store.getProfile(name);
                if (profile != null) cookieManagers.add(profile.getCookieManager());
            }
        }

        var deletions = new ArrayList<CompletableFuture<@Nullable Void>>(cookieManagers.size());
        for (CookieManager cookies : cookieManagers) {
            var deletion = new CompletableFuture<@Nullable Void>();
            cookies.removeSessionCookies(unused -> deletion.complete(null));
            deletions.add(deletion);
        }
        mSessionCookieCleanupPending = true;
        CompletableFuture.allOf(deletions.toArray(new CompletableFuture<?>[0]))
                .thenRunAsync(
                        () -> {
                            cookieManagers.forEach(CookieManager::flush);
                            var editor = preferences.edit();
                            if (clearDefault) editor.putInt(DEFAULT_PROFILE_BOOT, bootCount);
                            if (clearNamed) editor.putInt(NAMED_PROFILES_BOOT, bootCount);
                            if (!editor.commit()) {
                                editor.putInt(DEFAULT_PROFILE_BOOT, previousDefaultBoot)
                                        .putInt(NAMED_PROFILES_BOOT, previousNamedBoot)
                                        .apply();
                                throw new IllegalStateException(
                                        "Could not save cookie cleanup boot");
                            }
                        },
                        executor)
                .whenComplete(
                        (unused, failure) -> {
                            if (failure != null)
                                Log.w(TAG, "Session cookie cleanup failed", failure);
                            mApplicationContext
                                    .getMainExecutor()
                                    .execute(() -> mSessionCookieCleanupPending = false);
                        });
    }

    private static void checkMainThread() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            throw new IllegalStateException("WebView profiles require the main thread");
        }
    }

    final class PrivateProfile {
        private final PrivateProfileKey mKey;
        private final String mName = PRIVATE_PROFILE_PREFIX + UUID.randomUUID();
        private final WebViewSitePermissions mPermissions;
        private int mSessions;
        private boolean mStorageUsed;

        private PrivateProfile(PrivateProfileKey key) {
            mKey = key;
            mPermissions =
                    WebViewSitePermissions.inMemory(
                            mName, getRegularSitePermissions(getRegularProfileName(key.regularId())));
        }

        PageSession createSelected(
                Context context,
                Consumer<@Nullable View> surfaceChanged,
                PageLoadObserver observer,String id) {
            if (!EngineRegistry.SYSTEM.equals(id)) {
                var plugin = new PluginPageSession(context,id,surfaceChanged,observer,mPermissions,
                        mName,true,this::release,privateFactory(mKey,null),this::markStorageUsed);
                mSessions++;
                return plugin;
            }
            return create(context,surfaceChanged,observer);
        }

        WebViewPageSession create(Context context, Consumer<@Nullable View> surfaceChanged,
                PageLoadObserver observer) {
            WebViewPageSession session =
                    new WebViewPageSession(
                            context, mName, surfaceChanged, observer, mPermissions, this);
            mSessions++;
            return session;
        }

        void markStorageUsed() {
            mStorageUsed = true;
        }

        void release() {
            if (--mSessions != 0) return;
            mPrivateProfiles.remove(mKey);
            mPermissions.clearInMemory();
            mSiteData.remove(mName);
            if (!mStorageUsed) return;
            var store = ProfileStore.getInstance();
            try {
                store.deleteProfile(mName);
            } catch (IllegalStateException loadedProfile) {
                var profile = store.getProfile(mName);
                if (profile == null) return;
                if (supportsSiteDataDeletion()) {
                    WebStorageCompat.deleteBrowsingData(profile.getWebStorage(), () -> {});
                } else {
                    profile.getCookieManager().removeAllCookies(null);
                    profile.getWebStorage().deleteAllData();
                    profile.getGeolocationPermissions().clearAll();
                    try {
                        clearProfileCache(mApplicationContext, mName);
                    } catch (RuntimeException failure) {
                        Log.w(TAG, "Could not clear retired WebView cache", failure);
                    }
                }
            }
        }
    }
}

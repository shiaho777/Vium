package org.chromium.chrome.browser.engine.webview;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

@NullMarked
final class WebViewSiteData {
    record Entry(String origin, long knownStorageBytes) {}

    private final @Nullable SharedPreferences mPreferences;
    private final Set<String> mObservedOrigins;
    private long mGeneration;
    private int mClearing;

    WebViewSiteData(Context context, @Nullable String profileName, boolean offTheRecord) {
        mPreferences = offTheRecord ? null : context.getSharedPreferences(
                "vium_web_data_origins_" + (profileName == null ? "default" : profileName),
                Context.MODE_PRIVATE);
        mObservedOrigins = mPreferences == null
                ? new HashSet<>() : new HashSet<>(mPreferences.getStringSet("origins", Set.of()));
    }

    void observePage(WebView view, String url) {
        String origin = WebViewPermissionRequests.httpOrigin(url, true);
        if (origin == null || mClearing != 0 || !url.equals(view.getUrl())) return;
        long generation = mGeneration;
        var executor = view.getContext().getMainExecutor();
        CookieManager cookies = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
                ? WebViewCompat.getProfile(view).getCookieManager() : CookieManager.getInstance();
        CompletableFuture.supplyAsync(() -> {
            String header = cookies.getCookie(url);
            return header != null && !header.isEmpty();
        }).thenAcceptAsync(present -> {
            if (present) noteOrigin(origin, generation);
        }, executor);
        view.evaluateJavascript("(() => {try {return localStorage.length > 0;}"
                + "catch (_) {return false;}})()", result -> {
                    if (url.equals(view.getUrl()) && "true".equals(result)) {
                        noteOrigin(origin, generation);
                    }
                });
    }

    private void noteOrigin(String origin, long generation) {
        if (mGeneration != generation || mClearing != 0) return;
        if (mObservedOrigins.add(origin)) persist();
    }

    private void persist() {
        if (mPreferences != null) {
            mPreferences.edit().putStringSet("origins", new HashSet<>(mObservedOrigins)).apply();
        }
    }

    void getEntries(@Nullable WebStorage storage, Consumer<List<Entry>> callback) {
        if (storage == null) {
            callback.accept(List.of());
            return;
        }
        storage.getOrigins(raw -> {
            Map<String, Long> origins = new HashMap<>();
            for (String origin : mObservedOrigins) origins.put(origin, 0L);
            if (raw != null) {
                for (Object value : raw.values()) {
                    if (!(value instanceof WebStorage.Origin entry)) continue;
                    String origin = WebViewPermissionRequests.httpOrigin(entry.getOrigin(), true);
                    if (origin != null) origins.put(origin, Math.max(0, entry.getUsage()));
                }
            }
            var entries = new ArrayList<Entry>(origins.size());
            origins.forEach((origin, usage) -> entries.add(new Entry(origin, usage)));
            callback.accept(entries);
        });
    }

    void beginClearing() {
        mGeneration++;
        mClearing++;
    }

    void completeClearing(@Nullable String domain, boolean cleared) {
        mGeneration++;
        mClearing--;
        if (!cleared) return;
        if (domain == null) {
            mObservedOrigins.clear();
        } else {
            mObservedOrigins.removeIf(origin -> {
                String host = Uri.parse(origin).getHost();
                return host != null && (host.equals(domain) || host.endsWith("." + domain));
            });
        }
        persist();
    }
}

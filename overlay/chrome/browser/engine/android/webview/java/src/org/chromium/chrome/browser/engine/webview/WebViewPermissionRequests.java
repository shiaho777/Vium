package org.chromium.chrome.browser.engine.webview;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.view.View;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PageLoadObserver;
import org.chromium.chrome.browser.engine.PagePermissionRequest;
import org.chromium.chrome.browser.engine.PagePermissionRequest.Decision;
import org.chromium.chrome.browser.engine.PagePermissionRequest.Kind;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

@NullMarked
final class WebViewPermissionRequests {
    private record Pending(
            Object token, View view, PagePermissionRequest request, Consumer<Boolean> reply) {}

    private final IdentityHashMap<Object, Pending> mPending = new IdentityHashMap<>();
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final WebViewSitePermissions mSettings;
    private final Supplier<PageLoadObserver> mObserver;
    private final Function<View, @Nullable String> mTopLevelOrigin;
    private BooleanSupplier mProtectedMediaIdentifierPolicy = () -> true;

    WebViewPermissionRequests(
            WebViewSitePermissions settings,
            Supplier<PageLoadObserver> observer,
            Function<View, @Nullable String> topLevelOrigin) {
        mSettings = settings;
        mObserver = observer;
        mTopLevelOrigin = topLevelOrigin;
    }

    void setProtectedMediaIdentifierPolicy(BooleanSupplier policy) {
        mProtectedMediaIdentifierPolicy = policy;
    }

    void requestMedia(View view, PermissionRequest platformRequest) {
        String[] resources = platformRequest.getResources().clone();
        var kinds = EnumSet.noneOf(Kind.class);
        for (String resource : resources) {
            switch (resource) {
                case PermissionRequest.RESOURCE_VIDEO_CAPTURE -> kinds.add(Kind.CAMERA);
                case PermissionRequest.RESOURCE_AUDIO_CAPTURE -> kinds.add(Kind.MICROPHONE);
                case PermissionRequest.RESOURCE_MIDI_SYSEX -> kinds.add(Kind.MIDI_SYSEX);
                case PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID ->
                        kinds.add(Kind.PROTECTED_MEDIA_IDENTIFIER);
                default -> {
                    platformRequest.deny();
                    return;
                }
            }
        }
        if (kinds.size() > 1
                && (kinds.contains(Kind.MIDI_SYSEX) || kinds.contains(Kind.PROTECTED_MEDIA_IDENTIFIER))) {
            platformRequest.deny();
            return;
        }
        request(
                view,
                platformRequest,
                platformRequest.getOrigin().toString(),
                kinds,
                allow -> {
                    if (allow) platformRequest.grant(resources);
                    else platformRequest.deny();
                });
    }

    void requestLocation(
            View view, Object key, String origin, GeolocationPermissions.Callback callback) {
        cancel(key, true);
        request(
                view,
                key,
                origin,
                EnumSet.of(Kind.LOCATION),
                allow -> callback.invoke(origin, allow, false));
    }

    private void request(
            View view, Object key, String requested, Set<Kind> kinds, Consumer<Boolean> reply) {
        request(view, key, requested, kinds, false, reply);
    }

    void requestFromPlugin(
            View view, Object key, String requested, Set<Kind> kinds, Consumer<Boolean> reply) {
        request(view, key, requested, kinds, true, reply);
    }

    private void request(View view, Object key, String requested, Set<Kind> kinds,
            boolean plugin, Consumer<Boolean> reply) {
        String topLevel = mTopLevelOrigin.apply(view);
        String origin = secureOrigin(requested);
        if (topLevel == null || origin == null || kinds.isEmpty() || !isAllowedByPolicy(kinds)) {
            reply.accept(false);
            return;
        }
        boolean allAllowed = true;
        for (Kind kind : kinds) {
            Decision decision = mSettings.get(topLevel, origin, kind);
            if (decision == Decision.BLOCK || (decision == null && !mSettings.isEnabled(kind))) {
                reply.accept(false);
                return;
            }
            allAllowed &= hasSiteGrant(topLevel, origin, kind, decision);
        }
        if (allAllowed && (plugin || hasSystemPermissions(view.getContext(), kinds))) {
            reply.accept(true);
            return;
        }
        Object token = new Object();
        var request =
                new PagePermissionRequest(
                        origin,
                        topLevel,
                        kinds,
                        allAllowed,
                        plugin,
                        decision -> {
                            if (Looper.myLooper() == mHandler.getLooper())
                                respond(key, token, decision);
                            else mHandler.post(() -> respond(key, token, decision));
                        });
        mPending.put(key, new Pending(token, view, request, reply));
        mObserver.get().onPagePermissionRequested(request);
    }

    private void respond(Object key, Object token, Decision decision) {
        Pending pending = mPending.get(key);
        if (pending == null || pending.token() != token) return;
        mPending.remove(key);
        PagePermissionRequest request = pending.request();
        boolean stillVisible =
                request.getTopLevelOrigin().equals(mTopLevelOrigin.apply(pending.view()));
        if (!isAllowedByPolicy(request.getKinds())) {
            pending.reply().accept(false);
            return;
        }
        if (request.isSystemPermissionUpdate()) {
            boolean restored =
                    stillVisible
                            && decision == Decision.ALLOW
                            && hasSystemPermissions(pending.view().getContext(), request.getKinds());
            String topLevel = request.getTopLevelOrigin();
            String origin = request.getOrigin();
            for (Kind kind : request.getKinds()) {
                restored &=
                        hasSiteGrant(topLevel, origin, kind, mSettings.get(topLevel, origin, kind));
            }
            pending.reply().accept(restored);
            return;
        }
        boolean allowed =
                stillVisible
                        && (decision == Decision.ALLOW || decision == Decision.ALLOW_ONCE);
        if (allowed) {
            for (var kind : request.getKinds()) {
                if (mSettings.isBlocked(request.getTopLevelOrigin(), request.getOrigin(), kind)) {
                    allowed = false;
                    break;
                }
            }
        }
        if (!request.engineRequestsAndroidPermissions()) {
            allowed = allowed && hasSystemPermissions(pending.view().getContext(), request.getKinds());
        }
        if (stillVisible && (decision == Decision.BLOCK || allowed)) {
            mSettings.put(
                    request.getTopLevelOrigin(), request.getOrigin(), request.getKinds(), decision);
        }
        if (allowed && decision == Decision.ALLOW_ONCE) {
            mSettings.grantOnce(
                    this, request.getTopLevelOrigin(), request.getOrigin(), request.getKinds());
        }
        pending.reply().accept(allowed);
    }

    private boolean hasSiteGrant(
            String topLevel, String origin, Kind kind, @Nullable Decision decision) {
        return decision == Decision.ALLOW
                || (decision == null
                        && mSettings.isEnabled(kind)
                        && (mSettings.getDefaultDecision(kind) == Decision.ALLOW
                                || mSettings.hasOneTimeGrant(this, topLevel, origin, kind)));
    }

    private boolean isAllowedByPolicy(Set<Kind> kinds) {
        return !kinds.contains(Kind.PROTECTED_MEDIA_IDENTIFIER)
                || mProtectedMediaIdentifierPolicy.getAsBoolean();
    }

    void cancel(Object key, boolean denyRenderer) {
        Pending pending = mPending.remove(key);
        if (pending == null) return;
        if (denyRenderer) pending.reply().accept(false);
        mObserver.get().onPagePermissionRequestCanceled(pending.request());
    }

    void cancelAll() {
        mSettings.discardOneTimeGrants(this);
        for (Object key : new ArrayList<>(mPending.keySet())) cancel(key, true);
    }

    private static boolean hasSystemPermissions(Context context, Set<Kind> kinds) {
        for (Kind kind : kinds) {
            boolean granted =
                    switch (kind) {
                        case CAMERA -> hasPermission(context, Manifest.permission.CAMERA);
                        case MICROPHONE -> hasPermission(context, Manifest.permission.RECORD_AUDIO);
                        case MIDI_SYSEX, PROTECTED_MEDIA_IDENTIFIER, SOUND -> true;
                        case LOCATION ->
                                hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
                                        || hasPermission(
                                                context, Manifest.permission.ACCESS_FINE_LOCATION);
                    };
            if (!granted) return false;
        }
        return true;
    }

    private static boolean hasPermission(Context context, String permission) {
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    static @Nullable String secureOrigin(String value) {
        return httpOrigin(value, false);
    }

    static @Nullable String httpOrigin(String value, boolean allowInsecure) {
        URI url;
        try {
            url = new URI(value);
        } catch (URISyntaxException invalid) {
            return null;
        }
        String host = url.getHost();
        if (host == null) return null;
        String scheme = url.getScheme();
        boolean https = "https".equalsIgnoreCase(scheme);
        if (!https && !("http".equalsIgnoreCase(scheme)
                && (allowInsecure || WebViewPageSecurity.isLoopback(host)))) {
            return null;
        }
        int port = url.getPort();
        String origin = (https ? "https://" : "http://") + host.toLowerCase(Locale.ROOT);
        return port < 0 || port == (https ? 443 : 80) ? origin : origin + ":" + port;
    }
}

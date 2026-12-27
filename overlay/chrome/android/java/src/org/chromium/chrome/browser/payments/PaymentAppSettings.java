package org.chromium.chrome.browser.payments;

import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.util.Pair;

import org.chromium.base.Callback;
import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.components.payments.AndroidPaymentApps;
import org.chromium.content_public.browser.WebContents;
import org.chromium.url.GURL;

import java.util.Map;

@NullMarked
public final class PaymentAppSettings {
    public interface ServiceWorkerApps {
        void hasApps(Profile profile, Callback<Boolean> callback);

        void getApps(Profile profile, Callback<Map<String, Pair<String, Bitmap>>> callback);

        @Nullable WebContents openHandlerWindow(GURL url);
    }

    public interface AppsCallback {
        void onApps(
                Map<String, Pair<String, Drawable>> androidApps,
                Map<String, Pair<String, Bitmap>> serviceWorkerApps);
    }

    private PaymentAppSettings() {}

    private static class Holder {
        static final @Nullable ServiceWorkerApps INSTANCE =
                ServiceLoaderUtil.maybeCreate(ServiceWorkerApps.class);
    }

    public static void hasApps(Profile profile, Callback<Boolean> callback) {
        if (AndroidPaymentApps.hasAndroidPaymentApps()) {
            callback.onResult(true);
            return;
        }
        var workers = Holder.INSTANCE;
        if (workers == null) {
            callback.onResult(false);
        } else {
            workers.hasApps(profile, callback);
        }
    }

    public static void getApps(Profile profile, AppsCallback callback) {
        var workers = Holder.INSTANCE;
        if (workers == null) {
            callback.onApps(AndroidPaymentApps.getAndroidPaymentAppsInfo(), Map.of());
        } else {
            workers.getApps(
                    profile,
                    apps -> callback.onApps(AndroidPaymentApps.getAndroidPaymentAppsInfo(), apps));
        }
    }

    public static @Nullable WebContents openHandlerWindow(GURL url) {
        var workers = Holder.INSTANCE;
        return workers == null ? null : workers.openHandlerWindow(url);
    }
}

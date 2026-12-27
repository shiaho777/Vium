package org.chromium.chrome.browser.init;

import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.Log;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.content_public.browser.WebContents;
import org.chromium.url.GURL;
import org.chromium.url.Origin;

@NullMarked
public final class WarmupNetwork {
    private WarmupNetwork() {}

    public static void initialize(Profile profile) {
        WarmupNetworkJni.get().startPreconnectPredictorInitialization(profile);
    }

    public static void preconnect(Profile profile, String url) {
        WarmupNetworkJni.get().preconnectUrlAndSubresources(profile, url);
    }

    public static void prefetch(
            Tab spare, String url, boolean usePrefetchProxy, @Nullable String verifiedSourceOrigin) {
        WebContents webContents = spare.getWebContents();
        if (webContents == null) {
            Log.e("WarmupManager", "Prefetch failed because spare WebContents is null.");
            return;
        }

        GURL target = new GURL(url);
        Origin origin =
                verifiedSourceOrigin == null
                        ? Origin.createOpaqueOrigin()
                        : Origin.create(new GURL(verifiedSourceOrigin));
        WarmupNetworkJni.get().startPrefetchFromCct(webContents, target, usePrefetchProxy, origin);
    }

    @NativeMethods
    interface Natives {
        void startPreconnectPredictorInitialization(@JniType("Profile*") Profile profile);

        void preconnectUrlAndSubresources(
                @JniType("Profile*") Profile profile, @JniType("std::string") String url);

        void startPrefetchFromCct(
                @JniType("content::WebContents*") WebContents webContents,
                @JniType("GURL") GURL url,
                boolean usePrefetchProxy,
                @JniType("std::optional<url::Origin>") Origin verifiedSourceOrigin);
    }
}

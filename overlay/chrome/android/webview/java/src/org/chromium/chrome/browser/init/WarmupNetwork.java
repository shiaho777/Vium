package org.chromium.chrome.browser.init;

import android.os.PowerManager;

import org.chromium.base.ContextUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.datareduction.DataSaverOSSetting;
import org.chromium.chrome.browser.prefetch.settings.PreloadPagesSettingsBridge;
import org.chromium.chrome.browser.prefetch.settings.PreloadPagesState;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.tab.Tab;

@NullMarked
public final class WarmupNetwork {
    private WarmupNetwork() {}

    private static boolean isPreloadingAllowed(Profile profile) {
        if (profile.isOffTheRecord()
                || profile.shutdownStarted()
                || PreloadPagesSettingsBridge.getState(profile) == PreloadPagesState.NO_PRELOADING
                || DataSaverOSSetting.isDataSaverEnabled()) {
            return false;
        }
        PowerManager power =
                ContextUtils.getApplicationContext().getSystemService(PowerManager.class);
        return power == null || !power.isPowerSaveMode();
    }

    private static @Nullable String regularProfileId(Profile profile) {
        return profile.isInitialProfile() ? null : profile.getBaseName();
    }

    public static void initialize(Profile profile) {
        if (isPreloadingAllowed(profile)) {
            ChromeBrowserInitializer.getInstance().getBrowserStartup()
                    .prepareProfilePreconnect(regularProfileId(profile));
        }
    }

    public static void preconnect(Profile profile, String url) {
        if (isPreloadingAllowed(profile)) {
            ChromeBrowserInitializer.getInstance().getBrowserStartup()
                    .preconnect(regularProfileId(profile), url);
        }
    }

    public static void prefetch(
            Tab spare, String url, boolean usePrefetchProxy, @Nullable String verifiedSourceOrigin) {
        if (!usePrefetchProxy) prefetch(spare.getProfile(), url);
    }

    public static boolean prefetch(Profile profile, String url) {
        return isPreloadingAllowed(profile)
                && ChromeBrowserInitializer.getInstance().getBrowserStartup()
                        .prefetch(regularProfileId(profile), url);
    }
}

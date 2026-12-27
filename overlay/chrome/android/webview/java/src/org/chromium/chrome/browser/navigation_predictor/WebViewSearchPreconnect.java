package org.chromium.chrome.browser.navigation_predictor;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.init.WarmupNetwork;
import org.chromium.chrome.browser.preferences.Pref;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.chrome.browser.search_engines.ViumProfileSearchServices;
import org.chromium.components.user_prefs.UserPrefs;

@NullMarked
@ServiceImpl(NavigationPredictorBridge.Backend.class)
public final class WebViewSearchPreconnect implements NavigationPredictorBridge.Backend {
    @Override
    public void onResume(Profile profile, boolean warmStart) {
        if (profile.isOffTheRecord()
                || profile.shutdownStarted()
                || !UserPrefs.get(profile)
                        .getBoolean(Pref.SEARCH_SUGGEST_ENABLED)) {
            return;
        }
        var directory = ProfileManager.requireLocalOriginalProfileDirectory(profile);
        String origin = ViumProfileSearchServices.getPreconnectOrigin(directory);
        if (!origin.isEmpty()) WarmupNetwork.preconnect(profile, origin);
    }
}

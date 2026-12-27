package org.chromium.chrome.browser.navigation_predictor;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;

@NullMarked
@ServiceImpl(NavigationPredictorBridge.Backend.class)
public final class ChromiumSearchPreconnect implements NavigationPredictorBridge.Backend {
    @Override
    public void onResume(Profile profile, boolean warmStart) {
        var bindings = NavigationPredictorBridgeJni.get();
        if (warmStart) {
            bindings.onActivityWarmResumed(profile);
        } else {
            bindings.onColdStart(profile);
        }
    }

    @Override
    public void onPause(Profile profile) {
        NavigationPredictorBridgeJni.get().onPause(profile);
    }
}

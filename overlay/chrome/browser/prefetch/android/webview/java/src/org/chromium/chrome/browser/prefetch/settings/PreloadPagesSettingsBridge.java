package org.chromium.chrome.browser.prefetch.settings;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.policy.PolicyServiceFactory;
import org.chromium.chrome.browser.preferences.Pref;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.components.user_prefs.UserPrefs;

@NullMarked
public final class PreloadPagesSettingsBridge {
    private static final int NO_POLICY = -1;
    private static final int STANDARD = 0;
    private static final int WIFI_ONLY_DEPRECATED = 1;
    private static final int DISABLED = 2;
    private static final int EXTENDED = 3;

    private PreloadPagesSettingsBridge() {}

    public static @PreloadPagesState int getState(Profile profile) {
        int option = PolicyServiceFactory.getNetworkPredictionPolicy(false);
        if (option == NO_POLICY) {
            var prefs = UserPrefs.get(profile);
            if (!prefs.hasPrefPath(Pref.NETWORK_PREDICTION_OPTIONS)) {
                option = PolicyServiceFactory.getNetworkPredictionPolicy(true);
            }
            if (option == NO_POLICY) option = prefs.getInteger(Pref.NETWORK_PREDICTION_OPTIONS);
        }
        return switch (option) {
            case STANDARD, WIFI_ONLY_DEPRECATED -> PreloadPagesState.STANDARD_PRELOADING;
            case EXTENDED -> PreloadPagesState.EXTENDED_PRELOADING;
            default -> PreloadPagesState.NO_PRELOADING;
        };
    }

    public static void setState(Profile profile, @PreloadPagesState int state) {
        int option =
                switch (state) {
                    case PreloadPagesState.STANDARD_PRELOADING -> STANDARD;
                    case PreloadPagesState.EXTENDED_PRELOADING -> EXTENDED;
                    case PreloadPagesState.NO_PRELOADING -> DISABLED;
                    default -> throw new IllegalArgumentException("Invalid preloading state");
                };
        UserPrefs.get(profile).setInteger(Pref.NETWORK_PREDICTION_OPTIONS, option);
    }

    public static boolean isNetworkPredictionManaged(Profile profile) {
        return PolicyServiceFactory.getNetworkPredictionPolicy(false) != NO_POLICY;
    }
}

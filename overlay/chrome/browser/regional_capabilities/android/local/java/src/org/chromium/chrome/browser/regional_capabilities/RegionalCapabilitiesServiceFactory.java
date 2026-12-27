package org.chromium.chrome.browser.regional_capabilities;

import org.chromium.base.ResettersForTesting;
import org.chromium.base.ThreadUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.components.regional_capabilities.RegionalCapabilitiesService;
import org.chromium.components.search_engines.LocalProfileSearchServices;

@NullMarked
public class RegionalCapabilitiesServiceFactory {
    private static @Nullable RegionalCapabilitiesService sServiceForTesting;

    private RegionalCapabilitiesServiceFactory() {}

    public static RegionalCapabilitiesService getForProfile(Profile profile) {
        ThreadUtils.assertOnUiThread();
        if (sServiceForTesting != null) return sServiceForTesting;
        var directory = ProfileManager.requireLocalOriginalProfileDirectory(profile);
        return LocalProfileSearchServices.get().getRegionalCapabilitiesService(directory);
    }

    public static void setInstanceForTesting(RegionalCapabilitiesService service) {
        sServiceForTesting = service;
        ResettersForTesting.register(() -> sServiceForTesting = null);
    }
}

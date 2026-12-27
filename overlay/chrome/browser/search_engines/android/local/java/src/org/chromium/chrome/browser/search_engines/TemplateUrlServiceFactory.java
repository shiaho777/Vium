package org.chromium.chrome.browser.search_engines;

import org.chromium.base.ResettersForTesting;
import org.chromium.base.ThreadUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.components.search_engines.LocalProfileSearchServices;
import org.chromium.components.search_engines.TemplateUrlService;

@NullMarked
public class TemplateUrlServiceFactory {
    private static @Nullable TemplateUrlService sServiceForTesting;

    private TemplateUrlServiceFactory() {}

    public static TemplateUrlService getForProfile(Profile profile) {
        ThreadUtils.assertOnUiThread();
        if (sServiceForTesting != null) return sServiceForTesting;
        var directory = ProfileManager.requireLocalOriginalProfileDirectory(profile);
        return LocalProfileSearchServices.get().getTemplateUrlService(directory);
    }

    public static void setInstanceForTesting(TemplateUrlService service) {
        sServiceForTesting = service;
        ResettersForTesting.register(() -> sServiceForTesting = null);
    }
}

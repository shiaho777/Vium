package org.chromium.components.search_engines;

import org.chromium.base.ThreadUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.components.regional_capabilities.RegionalCapabilitiesService;

import java.io.File;

@NullMarked
public final class LocalProfileSearchServices {
    public interface Provider {
        TemplateUrlService getTemplateUrlService(File originalProfileDirectory);

        RegionalCapabilitiesService getRegionalCapabilitiesService(File originalProfileDirectory);
    }

    private static @Nullable Provider sProvider;

    private LocalProfileSearchServices() {}

    public static void install(Provider provider) {
        ThreadUtils.checkUiThread();
        if (sProvider != null && sProvider != provider) {
            throw new IllegalStateException("Local profile search service is already installed");
        }
        sProvider = provider;
    }

    public static Provider get() {
        ThreadUtils.checkUiThread();
        if (sProvider == null) {
            throw new IllegalStateException("Local profile search service is unavailable");
        }
        return sProvider;
    }
}

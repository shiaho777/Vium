package org.chromium.chrome.browser.search_engines;

import org.jni_zero.CalledByNative;
import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.LocaleUtils;
import org.chromium.base.StrictModeContext;
import org.chromium.build.annotations.NullMarked;
import org.chromium.components.regional_capabilities.RegionalCapabilitiesService;
import org.chromium.components.search_engines.LocalProfileSearchServices;
import org.chromium.components.search_engines.TemplateUrlService;

import java.io.File;

@JNINamespace("vium")
@NullMarked
public final class ViumProfileSearchServices implements LocalProfileSearchServices.Provider {
    private static final ViumProfileSearchServices PROVIDER = new ViumProfileSearchServices();

    private ViumProfileSearchServices() {}

    public static void install() {
        LocalProfileSearchServices.install(PROVIDER);
    }

    public static String getPreconnectOrigin(File originalProfileDirectory) {
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            return ViumProfileSearchServicesJni.get()
                    .getPreconnectOrigin(originalProfileDirectory.getAbsolutePath());
        }
    }

    @Override
    public TemplateUrlService getTemplateUrlService(File originalProfileDirectory) {
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            return ViumProfileSearchServicesJni.get()
                    .getTemplateUrlService(originalProfileDirectory.getAbsolutePath());
        }
    }

    @Override
    public RegionalCapabilitiesService getRegionalCapabilitiesService(File originalProfileDirectory) {
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            return ViumProfileSearchServicesJni.get()
                    .getRegionalCapabilitiesService(originalProfileDirectory.getAbsolutePath());
        }
    }

    @CalledByNative
    private static @JniType("std::string") String getApplicationLocale() {
        return LocaleUtils.getDefaultLocaleString();
    }

    @NativeMethods
    interface Natives {
        @JniType("std::string")
        String getPreconnectOrigin(@JniType("std::string") String profileDirectory);

        TemplateUrlService getTemplateUrlService(@JniType("std::string") String profileDirectory);

        RegionalCapabilitiesService getRegionalCapabilitiesService(
                @JniType("std::string") String profileDirectory);
    }
}

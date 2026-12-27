package org.chromium.chrome.browser.engine;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.LocaleUtils;
import org.chromium.base.StrictModeContext;
import org.chromium.build.annotations.NullMarked;

@JNINamespace("vium")
@NullMarked
public final class ViumOfflineErrorHtml {
    private ViumOfflineErrorHtml() {}

    public static String create(
            String url, boolean incognito, boolean canSave, boolean autoFetch, boolean allowDinosaur) {
        try (StrictModeContext ignored = StrictModeContext.allowDiskReads()) {
            return ViumOfflineErrorHtmlJni.get()
                    .create(
                            url,
                            LocaleUtils.getDefaultLocaleString(),
                            incognito,
                            canSave,
                            autoFetch,
                            allowDinosaur);
        }
    }

    @NativeMethods
    interface Natives {
        @JniType("std::string")
        String create(
                @JniType("std::string") String url,
                @JniType("std::string") String locale,
                boolean incognito,
                boolean canSave,
                boolean autoFetch,
                boolean allowDinosaur);
    }
}

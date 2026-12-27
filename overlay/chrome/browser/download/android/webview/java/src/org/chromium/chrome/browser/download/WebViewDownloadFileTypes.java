package org.chromium.chrome.browser.download;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
@JNINamespace("vium")
public final class WebViewDownloadFileTypes {
    private WebViewDownloadFileTypes() {}

    public static boolean requiresWarning(String filename, boolean userGesture) {
        return WebViewDownloadFileTypesJni.get().requiresWarning(filename, userGesture);
    }

    public static String generateFileName(String url, @Nullable String disposition, @Nullable String mime) {
        return WebViewDownloadFileTypesJni.get().generateFileName(url,
                disposition == null ? "" : disposition, mime == null ? "" : mime);
    }

    @NativeMethods
    interface Natives {
        @JniType("std::u16string") String generateFileName(@JniType("std::string") String url,
                @JniType("std::string") String disposition, @JniType("std::string") String mime);

        boolean requiresWarning(@JniType("std::string") String filename, boolean userGesture);
    }
}

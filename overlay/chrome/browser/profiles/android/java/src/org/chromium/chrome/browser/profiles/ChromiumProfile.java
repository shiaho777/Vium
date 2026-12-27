package org.chromium.chrome.browser.profiles;

import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.content_public.browser.WebContentsHandle;

@NullMarked
public final class ChromiumProfile {
    private ChromiumProfile() {}

    @NativeMethods
    public interface Natives {
        @Nullable Profile fromWebContents(@Nullable WebContentsHandle webContents);
    }
}

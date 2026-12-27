package org.chromium.chrome.browser.download;

import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.components.download.ResumeMode;
import org.chromium.components.offline_items_collection.FailState;

@NullMarked
public final class DownloadResumePolicy {
    private DownloadResumePolicy() {}

    public static @ResumeMode int getResumeMode(String url, @FailState int failState) {
        return DownloadResumePolicyJni.get().getResumeMode(url, failState);
    }

    @NativeMethods
    interface Natives {
        @ResumeMode
        int getResumeMode(
                @JniType("std::string") String url,
                @JniType("offline_items_collection::FailState") int failState);
    }
}

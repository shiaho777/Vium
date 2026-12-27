package org.chromium.chrome.browser.download;

import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;

@NullMarked
@ServiceImpl(DownloadUtils.NativePolicy.class)
public final class ChromiumDownloadPolicy implements DownloadUtils.NativePolicy {
    @Override
    public boolean isDownloadRestrictedByPolicy(Profile profile) {
        return ChromiumDownloadPolicyJni.get().isDownloadRestrictedByPolicy(profile);
    }

    @NativeMethods
    interface Natives {
        boolean isDownloadRestrictedByPolicy(@JniType("Profile*") Profile profile);
    }
}

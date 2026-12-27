package org.chromium.chrome.browser.history;

import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;

import java.io.File;

@NullMarked
final class HistoryDeletionBackend {
    private HistoryDeletionBackend() {}

    static Runnable observe(HistoryDeletionBridge bridge, Profile profile) {
        File directory = ProfileManager.getLocalOriginalProfileDirectory(profile);
        if (directory != null) return bridge.observeLocalDeletions(directory);

        long handle = HistoryDeletionBackendJni.get().init(bridge, profile);
        return () -> HistoryDeletionBackendJni.get().destroy(handle);
    }

    @NativeMethods
    interface Natives {
        long init(HistoryDeletionBridge self, @JniType("Profile*") Profile profile);

        void destroy(long nativeHistoryDeletionBridge);
    }
}

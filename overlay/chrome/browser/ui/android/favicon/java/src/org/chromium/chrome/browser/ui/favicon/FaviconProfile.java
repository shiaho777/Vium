package org.chromium.chrome.browser.ui.favicon;

import org.jni_zero.CalledByNative;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.content_public.browser.BrowserContextHandle;

import java.io.File;

@NullMarked
final class FaviconProfile {
    private FaviconProfile() {}

    @CalledByNative
    static @Nullable String getDirectory(BrowserContextHandle context) {
        if (!(context instanceof Profile profile)) return null;
        File directory = ProfileManager.getLocalOriginalProfileDirectory(profile);
        return directory == null ? null : directory.getAbsolutePath();
    }

    @CalledByNative
    static boolean isOffTheRecord(Profile profile) {
        return profile.isOffTheRecord();
    }
}

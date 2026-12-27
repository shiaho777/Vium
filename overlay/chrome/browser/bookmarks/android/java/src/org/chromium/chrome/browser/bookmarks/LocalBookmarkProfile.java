package org.chromium.chrome.browser.bookmarks;

import org.jni_zero.CalledByNative;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;

import java.io.File;

@NullMarked
final class LocalBookmarkProfile {
    private LocalBookmarkProfile() {}

    @CalledByNative
    static @Nullable String getDirectory(Profile profile) {
        File directory = ProfileManager.getLocalOriginalProfileDirectory(profile);
        return directory == null ? null : directory.getAbsolutePath();
    }

    @CalledByNative
    static Profile getOriginalProfile(Profile profile) {
        return profile.getOriginalProfile();
    }
}

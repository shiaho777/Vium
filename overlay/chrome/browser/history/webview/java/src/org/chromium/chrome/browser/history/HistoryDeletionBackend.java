package org.chromium.chrome.browser.history;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;

import java.io.File;

@NullMarked
final class HistoryDeletionBackend {
    private HistoryDeletionBackend() {}

    static Runnable observe(HistoryDeletionBridge bridge, Profile profile) {
        File directory = ProfileManager.getLocalOriginalProfileDirectory(profile);
        if (directory == null)
            throw new IllegalStateException("Local profile history is unavailable");
        return bridge.observeLocalDeletions(directory);
    }
}

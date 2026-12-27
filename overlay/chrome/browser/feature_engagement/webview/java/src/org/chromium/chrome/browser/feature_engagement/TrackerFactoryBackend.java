package org.chromium.chrome.browser.feature_engagement;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.ResettersForTesting;
import org.chromium.base.StrictModeContext;
import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.components.feature_engagement.Tracker;

import java.util.HashMap;
import java.util.Map;

@JNINamespace("vium")
@NullMarked
final class TrackerFactoryBackend {
    private static final Map<Profile, Tracker> sTestTrackers = new HashMap<>();

    private TrackerFactoryBackend() {}

    static Tracker getTrackerForProfile(Profile profile) {
        var testTracker = sTestTrackers.get(profile.getOriginalProfile());
        if (testTracker != null) return testTracker;
        var directory = ProfileManager.getLocalOriginalProfileDirectory(profile);
        if (directory == null) throw new IllegalStateException("Missing local browser profile");
        try (var ignored = StrictModeContext.allowDiskWrites()) {
            return TrackerFactoryBackendJni.get()
                    .getTrackerForLocalProfile(
                            directory.getAbsolutePath(),
                            TrackerFactory.isBlueBubbleCooldownGroupEnabled());
        }
    }

    static void setTestingFactory(Profile profile, Tracker testTracker) {
        sTestTrackers.put(profile.getOriginalProfile(), testTracker);
        ResettersForTesting.register(sTestTrackers::clear);
    }

    @NativeMethods
    interface Natives {
        Tracker getTrackerForLocalProfile(
                @JniType("std::string") String directory, boolean blueBubbleLimitsEnabled);
    }
}

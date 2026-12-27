package org.chromium.chrome.browser.feature_engagement;

import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.components.feature_engagement.Tracker;

@NullMarked
final class TrackerFactoryBackend {
    private TrackerFactoryBackend() {}

    static Tracker getTrackerForProfile(Profile profile) {
        profile.ensureNativeInitialized();
        return TrackerFactoryBackendJni.get().getTrackerForProfile(profile);
    }

    static void setTestingFactory(Profile profile, Tracker testTracker) {
        TrackerFactoryBackendJni.get().setTestingFactory(profile, testTracker);
    }

    @NativeMethods
    interface Natives {
        Tracker getTrackerForProfile(@JniType("Profile*") Profile profile);

        void setTestingFactory(@JniType("Profile*") Profile profile, Tracker testTracker);
    }
}

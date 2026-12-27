package org.chromium.chrome.browser.incognito;

import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.incognito.IncognitoUtils.LocalNetworkRestrictions;
import org.chromium.chrome.browser.profiles.Profile;

@NullMarked
public final class IncognitoPolicyBackend {
    private IncognitoPolicyBackend() {}

    static boolean isEnabled(Profile profile) {
        return IncognitoPolicyBackendJni.get().getIncognitoModeEnabled(profile);
    }

    static boolean isForced(Profile profile) {
        return IncognitoPolicyBackendJni.get().getIncognitoModeForced(profile);
    }

    static boolean isManaged(Profile profile) {
        return IncognitoPolicyBackendJni.get().getIncognitoModeManaged(profile);
    }

    static LocalNetworkRestrictions getLocalNetworkRestrictions(boolean forcedModeSupported) {
        return new LocalNetworkRestrictions(false, false);
    }

    @NativeMethods
    public interface Natives {
        boolean getIncognitoModeEnabled(@JniType("Profile*") Profile profile);

        boolean getIncognitoModeForced(@JniType("Profile*") Profile profile);

        boolean getIncognitoModeManaged(@JniType("Profile*") Profile profile);
    }
}

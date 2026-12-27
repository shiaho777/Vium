package org.chromium.chrome.browser.preferences;

import org.jni_zero.CalledByNative;
import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.library_loader.LibraryLoader;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.components.prefs.PrefService;
import org.chromium.components.user_prefs.UserPrefs;

@JNINamespace("vium")
@NullMarked
@ServiceImpl(ProfileManager.LocalNativePreferenceProvider.class)
public final class ProfilePreferences implements ProfileManager.LocalNativePreferenceProvider {
    @Override
    public @Nullable PrefService getNativePreferences(Profile profile) {
        if (!LibraryLoader.getInstance().isInitialized()) return null;
        if (!profile.isLocalProfile() || profile.isOffTheRecord()) return null;
        return getForProfile(profile);
    }

    public static PrefService getForProfile(Profile profile) {
        return ProfilePreferencesJni.get().getPreferences(getProfilePath(profile));
    }

    public static PrefService getForStartup(Profile profile, boolean restoreByDefault) {
        return ProfilePreferencesJni.get()
                .getStartupPreferences(getProfilePath(profile), restoreByDefault);
    }

    public static long getReaderPreferencesPointer(Profile profile) {
        return ProfilePreferencesJni.get().getReaderPreferencesPointer(getProfilePath(profile));
    }

    @CalledByNative
    @JniType("std::string")
    private static String getLanguageProfilePath(Profile profile) {
        UserPrefs.areNativePrefsLoaded(profile);
        return getProfilePath(profile);
    }

    @CalledByNative
    @JniType("std::string")
    private static String getProfilePath(Profile profile) {
        return ProfileManager.requireLocalOriginalProfileDirectory(profile).getAbsolutePath();
    }

    @NativeMethods
    interface Natives {
        PrefService getPreferences(@JniType("std::string") String profilePath);

        PrefService getStartupPreferences(
                @JniType("std::string") String profilePath, boolean restoreByDefault);

        long getReaderPreferencesPointer(@JniType("std::string") String profilePath);
    }
}

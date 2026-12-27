package org.chromium.chrome.browser.profiles;

import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.content_public.browser.WebContentsHandle;

import java.util.List;

@NullMarked
public final class ProfileManagerBackend {
    private ProfileManagerBackend() {}

    static @Nullable Profile fromWebContents(@Nullable WebContentsHandle webContents) {
        return ChromiumProfileJni.get().fromWebContents(webContents);
    }

    static Profile getLastUsedRegularProfile() {
        var local = ProfileManager.getLocalProfileManager();
        return local != null
                ? local.getLastUsedRegularProfile()
                : ProfileManagerBackendJni.get().getLastUsedRegularProfile();
    }

    static List<Profile> getLoadedProfiles() {
        var local = ProfileManager.getLocalProfileManager();
        return local != null
                ? local.getLoadedProfiles()
                : ProfileManagerBackendJni.get().getLoadedProfiles();
    }

    static void createMultiProfileAsync(String name, Callback<@Nullable Profile> callback) {
        var local = ProfileManager.getLocalProfileManager();
        if (local != null) {
            local.createProfileAsync(name, callback);
            return;
        }
        ProfileManagerBackendJni.get().createMultiProfileAsync(name, callback);
    }

    static void onProfileActivated(Profile profile) {
        var local = ProfileManager.getLocalProfileManager();
        if (local != null) {
            local.activate(profile);
            return;
        }
        ProfileManagerBackendJni.get().onProfileActivated(profile);
    }

    static void destroyWhenAppropriate(Profile profile) {
        var local = ProfileManager.getLocalProfileManager();
        if (local != null) {
            local.destroyOffTheRecordProfile(profile);
            return;
        }
        profile.ensureNativeInitialized();
        ProfileManagerBackendJni.get().destroyWhenAppropriate(profile);
    }

    @NativeMethods
    public interface Natives {
        Profile getLastUsedRegularProfile();

        void onProfileActivated(@JniType("Profile*") Profile profile);

        void destroyWhenAppropriate(@JniType("Profile*") Profile profile);

        @JniType("std::vector<Profile*>")
        List<Profile> getLoadedProfiles();

        void createMultiProfileAsync(
                @JniType("std::u16string") String name,
                @JniType("base::OnceCallback<void(Profile*)>")
                        Callback<@Nullable Profile> initializedCallback);
    }
}

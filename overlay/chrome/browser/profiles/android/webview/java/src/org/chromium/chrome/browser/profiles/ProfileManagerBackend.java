package org.chromium.chrome.browser.profiles;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.content_public.browser.WebContentsHandle;

import java.util.List;

@NullMarked
final class ProfileManagerBackend {
    private ProfileManagerBackend() {}

    static @Nullable Profile fromWebContents(@Nullable WebContentsHandle webContents) {
        if (webContents == null) return null;
        throw new IllegalStateException("Chromium WebContents profiles are unavailable");
    }

    static Profile getLastUsedRegularProfile() {
        return requireLocalManager().getLastUsedRegularProfile();
    }

    static List<Profile> getLoadedProfiles() {
        var local = ProfileManager.getLocalProfileManager();
        return local == null ? List.of() : local.getLoadedProfiles();
    }

    static void createMultiProfileAsync(String name, Callback<@Nullable Profile> callback) {
        requireLocalManager().createProfileAsync(name, callback);
    }

    static void onProfileActivated(Profile profile) {
        requireLocalManager().activate(profile);
    }

    static void destroyWhenAppropriate(Profile profile) {
        requireLocalManager().destroyOffTheRecordProfile(profile);
    }

    private static LocalProfileManager requireLocalManager() {
        var local = ProfileManager.getLocalProfileManager();
        if (local == null)
            throw new IllegalStateException("The local profile manager has not started");
        return local;
    }
}

package org.chromium.chrome.browser.sync;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.components.sync.SyncService;

@NullMarked
@ServiceImpl(SyncServiceFactory.Backend.class)
public final class ChromiumSyncService implements SyncServiceFactory.Backend {
    @Override
    public @Nullable SyncService getForProfile(Profile profile) {
        profile.ensureNativeInitialized();
        return SyncServiceFactoryJni.get().getForProfile(profile);
    }
}

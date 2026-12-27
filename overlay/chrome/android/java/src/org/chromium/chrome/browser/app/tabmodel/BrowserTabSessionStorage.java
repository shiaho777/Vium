package org.chromium.chrome.browser.app.tabmodel;

import static org.chromium.chrome.browser.tab.TabStateStorageFlagHelper.isTabStorageEnabled;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileKeyedMap;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.chrome.browser.tab.ScopedStorageBatch;
import org.chromium.chrome.browser.tab.TabSessionStorage;
import org.chromium.chrome.browser.tab.TabStateStorageServiceFactory;
import org.chromium.chrome.browser.tabpersistence.LocalTabSessionStorage;

@NullMarked
public final class BrowserTabSessionStorage {
    private static final ScopedStorageBatch EMPTY_BATCH = () -> {};
    private static final ProfileKeyedMap<LocalTabSessionStorage> LOCAL_STORES =
            ProfileKeyedMap.createMapOfDestroyables(
                    ProfileKeyedMap.ProfileSelection.REDIRECTED_TO_ORIGINAL);

    private BrowserTabSessionStorage() {}

    @ServiceImpl(TabStateStorageServiceFactory.LocalStorageProvider.class)
    public static final class LocalProvider implements TabStateStorageServiceFactory.LocalStorageProvider {
        @Override
        public @Nullable TabSessionStorage getForProfile(Profile profile) {
            return getLocalStore(profile);
        }
    }

    public static @Nullable TabSessionStorage getForProfile(Profile profile) {
        TabSessionStorage storage = TabStateStorageServiceFactory.getForProfile(profile);
        if (storage != null || !profile.isLocalProfile()) return storage;
        return getLocalStore(profile);
    }

    private static @Nullable LocalTabSessionStorage getLocalStore(Profile profile) {
        var directory = ProfileManager.getLocalOriginalProfileDirectory(profile);
        if (directory == null) return null;
        return LOCAL_STORES.getForProfile(profile, unused -> new LocalTabSessionStorage(directory));
    }

    public static ScopedStorageBatch createBatch(Profile profile) {
        if (!profile.isLocalProfile()) return TabStateStorageServiceFactory.createBatch(profile);
        if (!isTabStorageEnabled()) return EMPTY_BATCH;
        TabSessionStorage storage = getForProfile(profile);
        return storage == null ? EMPTY_BATCH : storage.createBatch();
    }
}

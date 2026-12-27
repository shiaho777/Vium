package org.chromium.chrome.browser.tab;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ChromiumTabStorageBindings.class)
public final class ChromiumTabStorageBindingsImpl implements ChromiumTabStorageBindings {
    @Override
    public TabStateStorageService.Natives service() {
        return TabStateStorageServiceJni.get();
    }

    @Override
    public TabStateStorageServiceFactory.Natives factory() {
        return TabStateStorageServiceFactoryJni.get();
    }

    @Override
    public StorageCollectionSynchronizer.Natives synchronizer() {
        return StorageCollectionSynchronizerJni.get();
    }

    @Override
    public CollectionStorageObserverFactory.Natives observerFactory() {
        return CollectionStorageObserverFactoryJni.get();
    }

    @Override
    public StorageRestoreOrchestratorFactory.Natives restoreFactory() {
        return StorageRestoreOrchestratorFactoryJni.get();
    }

    @Override
    public TrustedCdn.Natives trustedCdn() {
        return TrustedCdnJni.get();
    }

    @Override
    public WebContentsState.Natives pageState() {
        return WebContentsStateJni.get();
    }
}

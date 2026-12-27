package org.chromium.chrome.browser.tab;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public interface ChromiumTabStorageBindings {
    TabStateStorageService.Natives service();

    TabStateStorageServiceFactory.Natives factory();

    StorageCollectionSynchronizer.Natives synchronizer();

    CollectionStorageObserverFactory.Natives observerFactory();

    StorageRestoreOrchestratorFactory.Natives restoreFactory();

    TrustedCdn.Natives trustedCdn();

    WebContentsState.Natives pageState();

    static @Nullable ChromiumTabStorageBindings maybeGet() {
        return Holder.INSTANCE;
    }

    static ChromiumTabStorageBindings get() {
        var bindings = maybeGet();
        if (bindings == null) throw new IllegalStateException("Chromium tab storage is unavailable");
        return bindings;
    }

    final class Holder {
        private static final @Nullable ChromiumTabStorageBindings INSTANCE =
                ServiceLoaderUtil.maybeCreate(ChromiumTabStorageBindings.class);
    }
}

package org.chromium.chrome.browser.tab;

import org.chromium.base.lifetime.Destroyable;
import org.chromium.build.annotations.NullMarked;

@NullMarked
public interface TabCollectionStorage extends Destroyable {
    void startRestore(StorageLoadedData data);

    void startTracking();

    void saveStructureSnapshot(boolean clearUnusedNodes, Runnable callback);

    void flushPendingStructureSnapshot();

    void cancelRestore();
}

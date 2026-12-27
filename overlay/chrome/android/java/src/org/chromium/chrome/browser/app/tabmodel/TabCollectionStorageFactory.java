package org.chromium.chrome.browser.app.tabmodel;

import static org.chromium.build.NullUtil.assertNonNull;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.tab.StorageCollectionSynchronizer;
import org.chromium.chrome.browser.tab.TabCollectionStorage;
import org.chromium.chrome.browser.tab.TabSessionStorage;
import org.chromium.chrome.browser.tabmodel.ChromiumTabModelCollections;
import org.chromium.chrome.browser.tabmodel.TabModel;
import org.chromium.chrome.browser.tabpersistence.LocalTabSessionStorage;

@NullMarked
final class TabCollectionStorageFactory {
    private TabCollectionStorageFactory() {}

    static TabCollectionStorage create(TabModel model, String windowTag, TabSessionStorage storage) {
        if (storage instanceof LocalTabSessionStorage local) {
            return new LocalTabCollectionStorage(model, local, windowTag);
        }
        return new StorageCollectionSynchronizer(
                assertNonNull(model.getProfile()),
                assertNonNull(ChromiumTabModelCollections.getCollection(model)));
    }
}

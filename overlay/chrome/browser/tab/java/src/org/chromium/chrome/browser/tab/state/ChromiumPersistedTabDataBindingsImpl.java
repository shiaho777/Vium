package org.chromium.chrome.browser.tab.state;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ChromiumPersistedTabDataBindings.class)
public final class ChromiumPersistedTabDataBindingsImpl implements ChromiumPersistedTabDataBindings {
    @Override
    public LevelDBPersistedDataStorage.Natives storage() {
        return LevelDBPersistedDataStorageJni.get();
    }

    @Override
    public PersistedTabData.Natives tabData() {
        return PersistedTabDataJni.get();
    }
}

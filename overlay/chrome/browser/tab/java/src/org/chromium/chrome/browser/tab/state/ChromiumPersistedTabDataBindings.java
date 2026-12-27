package org.chromium.chrome.browser.tab.state;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public interface ChromiumPersistedTabDataBindings {
    LevelDBPersistedDataStorage.Natives storage();

    PersistedTabData.Natives tabData();

    static ChromiumPersistedTabDataBindings get() {
        var bindings = Holder.INSTANCE;
        if (bindings == null) throw new IllegalStateException("Chromium tab metadata is unavailable");
        return bindings;
    }

    final class Holder {
        private static final @Nullable ChromiumPersistedTabDataBindings INSTANCE =
                ServiceLoaderUtil.maybeCreate(ChromiumPersistedTabDataBindings.class);
    }
}

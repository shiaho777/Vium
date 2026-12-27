package org.chromium.chrome.browser.app.tabmodel;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.tab.TabSavedPageStateCodec;
import org.chromium.chrome.browser.tabpersistence.TabStateFileManager;

@NullMarked
public final class TabStateFiles {
    private static final TabStateFileManager INSTANCE =
            new TabStateFileManager(new TabSavedPageStateCodec());

    private TabStateFiles() {}

    public static TabStateFileManager get() {
        return INSTANCE;
    }
}

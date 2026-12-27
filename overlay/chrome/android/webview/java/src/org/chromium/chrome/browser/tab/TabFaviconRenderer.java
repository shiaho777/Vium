package org.chromium.chrome.browser.tab;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
final class TabFaviconRenderer {
    private TabFaviconRenderer() {}

    static TabFavicon.@Nullable Renderer create(Tab tab, int navigationTransitionFaviconSize) {
        return null;
    }
}

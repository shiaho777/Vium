package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;

@NullMarked
public interface PreparedPage {
    void setViewportSize(int width, int height);

    void attach();

    default void reportInitialLoad() {}
}

package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;

@NullMarked
public interface DeferredNavigation {
    String url();

    void discard();
}

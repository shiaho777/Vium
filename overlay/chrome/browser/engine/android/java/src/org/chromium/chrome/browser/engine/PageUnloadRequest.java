package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;

@NullMarked
public interface PageUnloadRequest {
    void suppressAutomaticClose();

    void dispatch();

    boolean isCurrent();
}

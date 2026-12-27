package org.chromium.chrome.browser.engine;

import android.view.View;

import org.chromium.build.annotations.NullMarked;

@NullMarked
public interface OfflineArchiveView extends AutoCloseable {
    View getView();

    void reload();

    @Override
    void close();
}

package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;

@NullMarked
public interface OfflineErrorView {
    enum Action {
        SAVE_FOR_LATER,
        CANCEL_SAVE,
        DOWNLOAD
    }

    void updateAutoFetchState(boolean scheduled, boolean canSchedule);
}

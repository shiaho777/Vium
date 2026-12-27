package org.chromium.chrome.browser.history;

import org.chromium.base.UserData;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.tab.Tab;

@NullMarked
public final class HistoryTabHelper implements UserData {
    private @Nullable String mAppId;
    private boolean mClearAfterVisit;

    private HistoryTabHelper() {}

    public static HistoryTabHelper from(Tab tab) {
        var helper = get(tab);
        if (helper == null) {
            helper =
                    tab.getUserDataHost()
                            .setUserData(HistoryTabHelper.class, new HistoryTabHelper());
        }
        return helper;
    }

    public static @Nullable HistoryTabHelper get(Tab tab) {
        return tab.getUserDataHost().getUserData(HistoryTabHelper.class);
    }

    public void setAppId(String appId) {
        mAppId = appId;
        mClearAfterVisit = false;
    }

    public void setAppIdForViewIntent(String appId) {
        mAppId = appId;
        mClearAfterVisit = true;
    }

    public @Nullable String getLocalHistoryAppId() {
        return mAppId;
    }

    public void onLocalVisitRecorded() {
        if (!mClearAfterVisit) return;
        mAppId = null;
        mClearAfterVisit = false;
    }

    public static @Nullable String getAppIdForTesting(Tab tab) {
        var helper = get(tab);
        return helper == null ? null : helper.getLocalHistoryAppId();
    }
}

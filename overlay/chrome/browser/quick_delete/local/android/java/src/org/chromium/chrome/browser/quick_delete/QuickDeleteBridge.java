package org.chromium.chrome.browser.quick_delete;

import org.chromium.base.CallbackController;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.browsing_data.TimePeriod;
import org.chromium.chrome.browser.history.LocalProfileHistory;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;

import java.io.File;
@NullMarked
class QuickDeleteBridge {
    public interface DomainVisitsCallback {
        void onLastVisitedDomainAndUniqueDomainCountReady(String lastVisitedDomain, int domainCount);
    }

    private final File mDirectory;
    private final DomainVisitsCallback mCallback;
    private @Nullable CallbackController mHistoryQuery;
    private boolean mDestroyed;

    public QuickDeleteBridge(Profile profile, DomainVisitsCallback callback) {
        mDirectory = ProfileManager.requireLocalOriginalProfileDirectory(profile);
        mCallback = callback;
    }

    public void destroy() {
        mDestroyed = true;
        if (mHistoryQuery != null) {
            mHistoryQuery.destroy();
            mHistoryQuery = null;
        }
    }

    public void restartCounterForTimePeriod(@TimePeriod int timePeriod) {
        if (mDestroyed) return;
        if (mHistoryQuery != null) mHistoryQuery.destroy();
        mHistoryQuery = new CallbackController();
        LocalProfileHistory.get()
                .getDomainVisits(
                        mDirectory,
                        timePeriod,
                        mHistoryQuery.makeCancelable(
                                visits ->
                                        mCallback.onLastVisitedDomainAndUniqueDomainCountReady(
                                                visits.lastVisitedDomain(), visits.domainCount())));
    }
}

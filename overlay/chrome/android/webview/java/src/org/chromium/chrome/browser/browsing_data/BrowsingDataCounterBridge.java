package org.chromium.chrome.browser.browsing_data;

import org.chromium.base.CallbackController;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.history.LocalProfileHistory;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;

import java.io.File;
import java.util.function.IntConsumer;

@NullMarked
public class BrowsingDataCounterBridge {
    public interface BrowsingDataCounterCallback {
        void onCounterFinished(String summary);
    }

    private final BrowsingDataCounterCallback mCallback;
    private @Nullable IntConsumer mCounter;
    private @Nullable CallbackController mCounterQuery;

    public BrowsingDataCounterBridge(
            Profile profile,
            BrowsingDataCounterCallback callback,
            @TimePeriod int selectedTimePeriod,
            int dataType) {
        mCallback = callback;
        File directory = ProfileManager.requireLocalOriginalProfileDirectory(profile);
        Profile original = profile.getOriginalProfile();
        mCounter =
                switch (dataType) {
                    case BrowsingDataType.HISTORY -> timePeriod -> updateHistory(directory, timePeriod);
                    case BrowsingDataType.FORM_DATA ->
                            timePeriod -> updateFormData(profile, timePeriod);
                    case BrowsingDataType.PASSWORDS ->
                            timePeriod -> updatePasswordData(profile, timePeriod);
                    case BrowsingDataType.SITE_SETTINGS ->
                            timePeriod -> updateSiteSettings(original, timePeriod);
                    case BrowsingDataType.TABS -> timePeriod -> updateTabs(original, timePeriod);
                    default -> null;
                };
        setSelectedTimePeriod(selectedTimePeriod);
    }

    public void setSelectedTimePeriod(@TimePeriod int selectedTimePeriod) {
        if (mCounter != null) mCounter.accept(selectedTimePeriod);
    }

    public void destroy() {
        mCounter = null;
        if (mCounterQuery != null) {
            mCounterQuery.destroy();
            mCounterQuery = null;
        }
    }

    private void updateHistory(File directory, @TimePeriod int timePeriod) {
        if (mCounterQuery != null) mCounterQuery.destroy();
        mCounterQuery = new CallbackController();
        LocalProfileHistory.get()
                .getHistorySummary(
                        directory,
                        timePeriod,
                        mCounterQuery.makeCancelable(mCallback::onCounterFinished));
    }

    private void updateFormData(Profile profile, @TimePeriod int timePeriod) {
        if (mCounterQuery != null) mCounterQuery.destroy();
        mCounterQuery = new CallbackController();
        var range = TimePeriodUtils.getDeletionRange(timePeriod, System.currentTimeMillis());
        BrowsingDataBridge.getLocalFormDataSummary(
                profile,
                range.beginInclusiveMillis(),
                range.endExclusiveMillis(),
                mCounterQuery.makeCancelable(mCallback::onCounterFinished));
    }

    private void updatePasswordData(Profile profile, @TimePeriod int timePeriod) {
        if (mCounterQuery != null) mCounterQuery.destroy();
        mCounterQuery = new CallbackController();
        var range = TimePeriodUtils.getDeletionRange(timePeriod, System.currentTimeMillis());
        BrowsingDataBridge.getLocalPasswordDataSummary(
                profile,
                range.beginInclusiveMillis(),
                range.endExclusiveMillis(),
                mCounterQuery.makeCancelable(mCallback::onCounterFinished));
    }

    private void updateSiteSettings(Profile profile, @TimePeriod int timePeriod) {
        var range = TimePeriodUtils.getDeletionRange(timePeriod, System.currentTimeMillis());
        mCallback.onCounterFinished(
                LocalBrowsingData.getSiteSettingsSummary(
                        profile.isInitialProfile() ? null : profile.getBaseName(),
                        range.beginInclusiveMillis(),
                        range.endExclusiveMillis()));
    }

    private void updateTabs(Profile profile, @TimePeriod int timePeriod) {
        var range = TimePeriodUtils.getDeletionRange(timePeriod, System.currentTimeMillis());
        var counts =
                ChromeLocalTabData.countTabs(
                        profile, range.beginMillisForTabs(), range.endExclusiveMillis());
        mCallback.onCounterFinished(
                LocalBrowsingData.formatTabsSummary(counts.tabs(), counts.windows()));
    }
}

package org.chromium.chrome.browser;

import android.text.TextUtils;

import org.chromium.base.Callback;
import org.chromium.base.LocaleUtils;
import org.chromium.base.ServiceLoaderUtil;
import org.chromium.base.TraceEvent;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.accessibility.settings.DeviceAccessibilitySettingsHandlerFactory;
import org.chromium.chrome.browser.browsing_data.BrowsingDataBridge;
import org.chromium.chrome.browser.browsing_data.BrowsingDataType;
import org.chromium.chrome.browser.browsing_data.TimePeriod;
import org.chromium.chrome.browser.feature_engagement.TrackerFactory;
import org.chromium.chrome.browser.metrics.VariationsSession;
import org.chromium.chrome.browser.password_manager.PasswordManagerLifecycleHelper;
import org.chromium.chrome.browser.preferences.ChromePreferenceKeys;
import org.chromium.chrome.browser.preferences.ChromeSharedPreferences;
import org.chromium.chrome.browser.privacy.settings.PasswordEchoSettingHandlerFactory;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.safety_hub.SafetyHubFetchServiceFactory;
import org.chromium.chrome.browser.translate.TranslateBridge;
import org.chromium.components.browser_ui.accessibility.FontSizePrefs;
import org.chromium.components.feature_engagement.EventConstants;
import org.chromium.components.user_prefs.UserPrefs;

@NullMarked
@ServiceImpl(ChromeActivitySessionTracker.ChromiumServices.class)
public final class ChromiumActivitySessionServices
        implements ChromeActivitySessionTracker.ChromiumServices {
    private final VariationsSession mVariationsSession;

    public ChromiumActivitySessionServices() {
        VariationsSession session = ServiceLoaderUtil.maybeCreate(VariationsSession.class);
        mVariationsSession = session == null ? new VariationsSession() : session;
    }

    @Override
    public void initialize() {
        mVariationsSession.initializeWithNative();
    }

    @Override
    public void getVariationsRestrictModeValue(Callback<String> callback) {
        mVariationsSession.getRestrictModeValue(callback);
    }

    @Override
    public @Nullable String getVariationsLatestCountry() {
        return mVariationsSession.getLatestCountry();
    }

    @Override
    public void onAppForegrounded() {
        ChromeLocalizationUtils.recordUiLanguageStatus();
        mVariationsSession.start();
    }

    @Override
    public void notifyPasswordManagerOfForegroundSession() {
        PasswordManagerLifecycleHelper.getInstance().onStartForegroundSession();
    }

    @Override
    public boolean onProfileForegrounded(Profile profile) {
        try (TraceEvent event =
                TraceEvent.scoped(
                        "ChromeActivitySessionTracker.handlePerProfileForegroundSessionStart")) {
            PasswordEchoSettingHandlerFactory.getForProfile(profile).updatePasswordEchoState();
            FontSizePrefs.setFontScaleFactor(UserPrefs.get(profile));
            DeviceAccessibilitySettingsHandlerFactory.getForProfile(profile)
                    .updateFontWeightAdjustment();
            updateAcceptLanguages(profile);
            SafetyHubFetchServiceFactory.getForProfile(profile).onForegroundSessionStart();
        }
        return true;
    }

    @Override
    public void onProfileBackgrounded(Profile profile) {
        TrackerFactory.getTrackerForProfile(profile)
                .notifyEvent(EventConstants.FOREGROUND_SESSION_DESTROYED);
    }

    private void updateAcceptLanguages(Profile profile) {
        String currentLocale = LocaleUtils.getDefaultLocaleListString();
        String previousLocale =
                ChromeSharedPreferences.getInstance()
                        .readString(ChromePreferenceKeys.APP_LOCALE, null);
        ChromeLocalizationUtils.recordLocaleUpdateStatus(previousLocale, currentLocale);
        if (TextUtils.equals(previousLocale, currentLocale)) return;

        ChromeSharedPreferences.getInstance()
                .writeString(ChromePreferenceKeys.APP_LOCALE, currentLocale);
        TranslateBridge.resetAcceptLanguages(profile, currentLocale);
        if (previousLocale != null) {
            BrowsingDataBridge.getForProfile(profile)
                    .clearBrowsingData(
                            null, new int[] {BrowsingDataType.CACHE}, TimePeriod.ALL_TIME);
        }
    }
}

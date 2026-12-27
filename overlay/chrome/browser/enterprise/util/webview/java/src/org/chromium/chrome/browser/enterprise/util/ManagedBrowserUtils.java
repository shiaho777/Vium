package org.chromium.chrome.browser.enterprise.util;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.policy.PolicyServiceFactory;
import org.chromium.chrome.browser.preferences.Pref;
import org.chromium.chrome.browser.prefs.LocalStatePrefs;
import org.chromium.chrome.browser.profiles.Profile;

@NullMarked
public final class ManagedBrowserUtils {
    private ManagedBrowserUtils() {}

    public static boolean isBrowserManaged(Profile profile) {
        return PolicyServiceFactory.isBrowserManaged();
    }

    public static boolean isProfileManaged(Profile profile) {
        return false;
    }

    public static String getTitle(@Nullable Profile profile) {
        return profile == null ? "" : PolicyServiceFactory.getBrowserManagementTitle();
    }

    public static boolean isBrowserReportingEnabled() {
        return LocalStatePrefs.get().getBoolean(Pref.CLOUD_REPORTING_ENABLED);
    }

    public static boolean isProfileReportingEnabled(Profile profile) {
        return false;
    }

    public static boolean isOnSecurityEventEnterpriseConnectorEnabled(Profile profile) {
        return false;
    }

    public static boolean isEnterpriseRealTimeUrlCheckModeEnabled(Profile profile) {
        return DataProtectionBridge.hasLocalRealtimeUrlCheckPolicy();
    }

    public static boolean isOnFileDownloadedEnterpriseConnectorEnabled(Profile profile) {
        return false;
    }
}

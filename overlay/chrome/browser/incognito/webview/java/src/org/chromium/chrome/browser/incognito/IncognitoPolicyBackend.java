package org.chromium.chrome.browser.incognito;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.engine.webview.WebViewProfileSessions;
import org.chromium.chrome.browser.incognito.IncognitoUtils.LocalNetworkRestrictions;
import org.chromium.chrome.browser.partnercustomizations.PartnerBrowserCustomizations;
import org.chromium.chrome.browser.policy.PolicyServiceFactory;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.components.supervised_user.ContentFiltersSettings;

@NullMarked
final class IncognitoPolicyBackend {
    private IncognitoPolicyBackend() {}

    static boolean isEnabled(Profile profile) {
        return !PartnerBrowserCustomizations.isIncognitoDisabled()
                && !ContentFiltersSettings.isDeviceSupervised()
                && !PolicyServiceFactory.getIncognitoRestrictions().disabled()
                && WebViewProfileSessions.supportsPrivateProfiles();
    }

    static boolean isForced(Profile profile) {
        return !PartnerBrowserCustomizations.isIncognitoDisabled()
                && !ContentFiltersSettings.isDeviceSupervised()
                && PolicyServiceFactory.getIncognitoRestrictions().forced()
                && WebViewProfileSessions.supportsPrivateProfiles();
    }

    static boolean isManaged(Profile profile) {
        return PolicyServiceFactory.getIncognitoRestrictions().managed();
    }

    static LocalNetworkRestrictions getLocalNetworkRestrictions(boolean forcedModeSupported) {
        var restrictions = PolicyServiceFactory.getIncognitoRestrictions();
        boolean disabledByPartner = PartnerBrowserCustomizations.isIncognitoDisabled();
        boolean supervised = ContentFiltersSettings.isDeviceSupervised();
        return new LocalNetworkRestrictions(
                supervised || (forcedModeSupported && restrictions.forced() && !disabledByPartner),
                supervised
                        || restrictions.disabled()
                        || restrictions.hasUrlRules()
                        || disabledByPartner);
    }
}

package org.chromium.chrome.browser.autofill;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.components.autofill.AutofillPolicyDataCategory;

@NullMarked
@JNINamespace("vium")
@ServiceImpl(PersonalDataManager.SettingsBackend.class)
public final class WebViewPersonalDataSettings implements PersonalDataManager.SettingsBackend {
    @Override
    public String getBasicCardIssuerNetwork(String cardNumber, boolean emptyIfInvalid) {
        return WebViewPersonalDataSettingsJni.get().getBasicCardIssuerNetwork(cardNumber, emptyIfInvalid);
    }

    @Override
    public String getDefaultCountryCodeForNewAddress() {
        return WebViewPersonalDataSettingsJni.get().getDefaultCountryCodeForNewAddress();
    }

    @Override
    public boolean isAutofillTypeDisabledByEnterprisePolicy(
            Profile profile, @AutofillPolicyDataCategory int category) {
        return WebViewPersonalDataSettingsJni.get().isAutofillTypeDisabledByEnterprisePolicy(
                ProfileManager.requireLocalOriginalProfileDirectory(profile).getAbsolutePath(),
                category);
    }

    @Override
    public boolean isValidIban(String ibanValue) {
        return WebViewPersonalDataSettingsJni.get().isValidIban(ibanValue);
    }

    @Override
    public boolean shouldShowAddIbanButtonOnSettingsPage(Profile profile) {
        return WebViewPersonalDataSettingsJni.get().shouldShowAddIbanButtonOnSettingsPage(
                ProfileManager.requireLocalOriginalProfileDirectory(profile).getAbsolutePath());
    }

    @NativeMethods
    interface Natives {
        @JniType("std::string")
        String getBasicCardIssuerNetwork(
                @JniType("std::u16string") String cardNumber, boolean emptyIfInvalid);

        @JniType("std::string")
        String getDefaultCountryCodeForNewAddress();

        boolean isAutofillTypeDisabledByEnterprisePolicy(
                @JniType("std::string") String profilePath, @AutofillPolicyDataCategory int category);

        boolean isValidIban(@JniType("std::u16string") String ibanValue);

        boolean shouldShowAddIbanButtonOnSettingsPage(@JniType("std::string") String profilePath);
    }
}

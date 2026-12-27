#include <string>

#include "base/android/jni_string.h"
#include "base/files/file_path.h"
#include "base/i18n/icubridge/default_icu_locale.h"
#include "base/i18n/timezone.h"
#include "chrome/browser/profiles/android/vium_profile_preferences.h"
#include "components/autofill/core/browser/data_model/payments/iban_util.h"
#include "components/autofill/core/browser/data_quality/payment_request_data.h"
#include "components/autofill/core/browser/geo/autofill_country.h"
#include "components/autofill/core/browser/permissions/autofill_policy_rules.h"
#include "url/gurl.h"

#include "chrome/browser/autofill/android/webview_personal_data_settings_jni/WebViewPersonalDataSettings_jni.h"

namespace vium {

static std::string JNI_WebViewPersonalDataSettings_GetBasicCardIssuerNetwork(
    const std::u16string& card_number,
    bool empty_if_invalid) {
  return autofill::data_util::GetBasicCardIssuerNetworkForNumber(card_number,
                                                                 empty_if_invalid);
}

static std::string JNI_WebViewPersonalDataSettings_GetDefaultCountryCodeForNewAddress() {
  return autofill::AutofillCountry::GetDefaultCountryCodeForNewAddress(
             autofill::GeoIpCountryCode(), base::i18n::GetDefaultIcuLocale())
      .value();
}

static bool JNI_WebViewPersonalDataSettings_IsAutofillTypeDisabledByEnterprisePolicy(
    const std::string& profile_path,
    int32_t category) {
  using Category = autofill::AutofillPolicyDataCategory;
  if (category < 0 || category > static_cast<int32_t>(Category::kMaxValue)) {
    return true;
  }
  return autofill::policy_rules::IsAutofillTypeDisabledByEnterprisePolicy(
      GetLocalProfilePreferences(base::FilePath(profile_path)), GURL(),
      static_cast<Category>(category));
}

static bool JNI_WebViewPersonalDataSettings_IsValidIban(const std::u16string& iban_value) {
  return autofill::IsValidIban(iban_value);
}

static bool JNI_WebViewPersonalDataSettings_ShouldShowAddIbanButtonOnSettingsPage(
    const std::string& profile_path) {
  auto country = base::CountryCodeForCurrentTimezone();
  if (country.empty()) {
    country = autofill::AutofillCountry::CountryCodeForLocale(
        base::i18n::GetDefaultIcuLocale());
  }
  return autofill::ShouldShowIbanOnSettingsPage(
      country, &GetLocalProfilePreferences(base::FilePath(profile_path)));
}

}

DEFINE_JNI(WebViewPersonalDataSettings)

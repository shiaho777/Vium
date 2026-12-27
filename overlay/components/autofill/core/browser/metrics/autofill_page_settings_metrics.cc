#include "components/autofill/core/browser/metrics/autofill_settings_metrics.h"

#include <optional>
#include <string_view>

#include "base/feature_list.h"
#include "base/metrics/histogram_functions.h"
#include "components/autofill/core/browser/foundations/autofill_client.h"
#include "components/autofill/core/browser/permissions/autofill_policy_rules.h"
#include "components/autofill/core/common/autofill_features.h"
#include "components/autofill/core/common/autofill_prefs.h"
#include "components/prefs/pref_service.h"

namespace autofill::autofill_metrics {

namespace internal {
AutofillPreferenceSetter GetAutofillPreferenceSetter(
    const PrefService::Preference* pref);
std::optional<AutofillPreferenceSetter> GetDisabledReason(
    const PrefService& prefs,
    std::string_view user_pref_name);
}

namespace {

using internal::GetAutofillPreferenceSetter;
using internal::GetDisabledReason;

std::optional<AutofillPreferenceSetter> GetDisabledReasonAtPageLoad(
    const AutofillClient& client,
    std::string_view user_pref_name,
    AutofillPolicyDataCategory category) {
  const PrefService* prefs = client.GetPrefs();
  if (!prefs) {
    return std::nullopt;
  }

  if (std::optional<AutofillPreferenceSetter> pref_reason =
          GetDisabledReason(*prefs, user_pref_name)) {
    return pref_reason;
  }

  if (base::FeatureList::IsEnabled(
          features::kAutofillEnableAutofillSettingsEnterprisePolicy) &&
      client.IsAutofillTypeBlockedByPolicy(
          client.GetLastCommittedPrimaryMainFrameURL(), category)) {
    if (const PrefService::Preference* pref =
            prefs->FindPreference(prefs::kAutofillTypesBlocked)) {
      return GetAutofillPreferenceSetter(pref);
    }
  }
  return std::nullopt;
}

}

void LogAutofillProfileDisabledReasonAtPageLoad(const AutofillClient& client) {
  std::optional<AutofillPreferenceSetter> reason = GetDisabledReasonAtPageLoad(
      client, prefs::kAutofillProfileEnabled,
      AutofillPolicyDataCategory::kContactInfo);
  if (reason.has_value()) {
    base::UmaHistogramEnumeration("Autofill.Address.DisabledReason.PageLoad",
                                  *reason);
  }
}

void LogAutofillPaymentMethodsDisabledReasonAtPageLoad(
    const AutofillClient& client) {
  std::optional<AutofillPreferenceSetter> reason = GetDisabledReasonAtPageLoad(
      client, prefs::kAutofillCreditCardEnabled,
      AutofillPolicyDataCategory::kPayments);
  if (reason.has_value()) {
    base::UmaHistogramEnumeration("Autofill.CreditCard.DisabledReason.PageLoad",
                                  *reason);
  }
}

void LogAutofillAiSettingsAtPageLoad(const AutofillClient& client) {
  if (std::optional<AutofillPreferenceSetter> reason =
          GetDisabledReasonAtPageLoad(
              client, prefs::kAutofillAiIdentityEntitiesEnabled,
              AutofillPolicyDataCategory::kIdentityDocs)) {
    base::UmaHistogramEnumeration(
        "Autofill.IdentityDocs.DisabledReason.PageLoad", *reason);
  }

  if (std::optional<AutofillPreferenceSetter> reason =
          GetDisabledReasonAtPageLoad(
              client, prefs::kAutofillAiTravelEntitiesEnabled,
              AutofillPolicyDataCategory::kTravel)) {
    base::UmaHistogramEnumeration("Autofill.Travel.DisabledReason.PageLoad",
                                  *reason);
  }

  if (std::optional<AutofillPreferenceSetter> reason =
          GetDisabledReasonAtPageLoad(
              client, prefs::kAutofillAiShoppingEntitiesEnabled,
              AutofillPolicyDataCategory::kShopping)) {
    base::UmaHistogramEnumeration("Autofill.Shopping.DisabledReason.PageLoad",
                                  *reason);
  }
}

}

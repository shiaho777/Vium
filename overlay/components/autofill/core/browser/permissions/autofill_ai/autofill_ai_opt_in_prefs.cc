#include "components/autofill/core/browser/permissions/autofill_ai/autofill_ai_opt_in_prefs.h"

#include "base/feature_list.h"
#include "base/values.h"
#include "components/autofill/core/common/autofill_debug_features.h"
#include "components/autofill/core/common/autofill_features.h"
#include "components/autofill/core/common/autofill_prefs.h"
#include "components/prefs/pref_service.h"
#include "components/signin/public/base/consent_level.h"
#include "components/signin/public/identity_manager/account_info.h"
#include "components/signin/public/identity_manager/identity_manager.h"
#include "components/sync/base/account_pref_utils.h"
#include "google_apis/gaia/gaia_id.h"

namespace autofill {

// Returns the `GaiaIdHash` for the signed in account if there is one or
// `std::nullopt` otherwise.
[[nodiscard]] std::optional<signin::GaiaIdHash> GetAccountGaiaIdHash(
    const signin::IdentityManager* identity_manager) {
  if (!identity_manager) {
    return std::nullopt;
  }
  GaiaId gaia_id =
      identity_manager->GetPrimaryAccountInfo(signin::ConsentLevel::kSignin)
          .gaia;
  if (gaia_id.empty()) {
    return std::nullopt;
  }
  return signin::GaiaIdHash::FromGaiaId(gaia_id);
}

bool GetAutofillAiOptInStatus(const PrefService* prefs,
                              const signin::IdentityManager* identity_manager) {
  if (!prefs) {
    return false;
  }

  if (base::FeatureList::IsEnabled(features::debug::kAutofillAiForceOptIn)) {
    return true;
  }

  if (base::FeatureList::IsEnabled(features::kAutofillAiUsePrivateAi)) {
    return prefs->GetBoolean(prefs::kAutofillAiPrivateInferenceOptInStatus) &&
           !prefs
                ->GetTime(
                    prefs::kAutofillAiPrivateInferenceNoticeShownTimestamp)
                .is_null();
  }

  return GetObsoleteAutofillAiOptInStatus(prefs, identity_manager);
}

bool GetObsoleteAutofillAiOptInStatus(
    const PrefService* prefs,
    const signin::IdentityManager* identity_manager) {
  if (!prefs) {
    return false;
  }

  if (base::FeatureList::IsEnabled(features::debug::kAutofillAiForceOptIn)) {
    return true;
  }

  const std::optional<signin::GaiaIdHash> signed_in_hash =
      GetAccountGaiaIdHash(identity_manager);
  if (!signed_in_hash) {
    return false;
  }
  const base::Value* value = syncer::GetAccountKeyedPrefValue(
      prefs, prefs::kAutofillAiOptInStatus, *signed_in_hash);
  return value && value->GetIfBool().value_or(false);
}

}

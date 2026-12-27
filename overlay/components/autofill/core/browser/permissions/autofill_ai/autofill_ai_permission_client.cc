#include "components/autofill/core/browser/permissions/autofill_ai/autofill_ai_permission_util.h"

#include "components/autofill/core/browser/foundations/autofill_client.h"
#include "components/autofill/core/browser/permissions/autofill_ai/autofill_ai_opt_in_prefs.h"
#include "components/personal_context/core/personal_context_eligibility_state.h"

namespace autofill {

bool MayPerformAutofillAiAction(const AutofillClient& client,
                                AutofillAiAction action,
                                std::optional<EntityType> entity_type,
                                std::string* debug_message) {
  return MayPerformAutofillAiAction(
#if !BUILDFLAG(IS_FUCHSIA)
      client.GetGoogleGroupsManager(),
#endif
      client.GetPrefs(), client.GetEntityDataManager(),
      client.GetIdentityManager(), client.GetSyncService(),
      client.IsWalletPublicPassStorageEnabled(), client.IsOffTheRecord(),
      client.GetVariationConfigCountryCode(),
      client.GetPersonalContextEligibilityState(), action, entity_type,
      debug_message);
}

bool GetAutofillAiOptInStatus(const AutofillClient& client) {
  return GetAutofillAiOptInStatus(client.GetPrefs(),
                                  client.GetIdentityManager());
}

bool SetAutofillAiOptInStatus(AutofillClient& client,
                              AutofillAiOptInStatus opt_in_status) {
  return SetAutofillAiOptInStatus(
#if !BUILDFLAG(IS_FUCHSIA)
      client.GetGoogleGroupsManager(),
#endif
      client.GetPrefs(), client.GetEntityDataManager(),
      client.GetIdentityManager(), client.GetSyncService(),
      client.IsWalletPublicPassStorageEnabled(), client.IsOffTheRecord(),
      client.GetVariationConfigCountryCode(),
      client.GetPersonalContextEligibilityState(), opt_in_status);
}

bool IsAutofillAiEntityTypeBlockedByPolicy(const AutofillClient& client,
                                           const GURL& url,
                                           EntityType entity_type) {
  switch (entity_type.name()) {
    case EntityTypeName::kNationalIdCard:
    case EntityTypeName::kPassport:
    case EntityTypeName::kDriversLicense:
      return client.IsAutofillTypeBlockedByPolicy(
          url, AutofillClient::AutofillPolicyDataCategory::kIdentityDocs);
    case EntityTypeName::kVehicle:
    case EntityTypeName::kFlightReservation:
    case EntityTypeName::kRedressNumber:
    case EntityTypeName::kKnownTravelerNumber:
      return client.IsAutofillTypeBlockedByPolicy(
          url, AutofillClient::AutofillPolicyDataCategory::kTravel);
    case EntityTypeName::kOrder:
    case EntityTypeName::kShipment:
      return client.IsAutofillTypeBlockedByPolicy(
          url, AutofillClient::AutofillPolicyDataCategory::kShopping);
  }
  return false;
}

}

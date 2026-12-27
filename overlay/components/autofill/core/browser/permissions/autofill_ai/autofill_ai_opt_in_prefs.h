#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_PERMISSIONS_AUTOFILL_AI_AUTOFILL_AI_OPT_IN_PREFS_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_PERMISSIONS_AUTOFILL_AI_AUTOFILL_AI_OPT_IN_PREFS_H_

#include <optional>

#include "components/signin/public/base/gaia_id_hash.h"

class PrefService;

namespace signin {
class IdentityManager;
}

namespace autofill {

[[nodiscard]] std::optional<signin::GaiaIdHash> GetAccountGaiaIdHash(
    const signin::IdentityManager* identity_manager);
[[nodiscard]] bool GetAutofillAiOptInStatus(
    const PrefService* prefs,
    const signin::IdentityManager* identity_manager);
[[nodiscard]] bool GetObsoleteAutofillAiOptInStatus(
    const PrefService* prefs,
    const signin::IdentityManager* identity_manager);

}

#endif

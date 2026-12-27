#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_PERMISSIONS_AUTOFILL_POLICY_RULES_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_PERMISSIONS_AUTOFILL_POLICY_RULES_H_

#include <optional>

#include "components/autofill/core/browser/permissions/autofill_policy_data_category.h"
#include "components/autofill/core/common/dense_set.h"
#include "components/content_settings/core/common/content_settings_pattern.h"

class GURL;
class PrefService;
namespace base {
class Value;
}

namespace autofill::policy_rules {

struct ParsedPolicyEntry {
  ContentSettingsPattern pattern;
  DenseSet<AutofillPolicyDataCategory> categories;
};

bool IsCategoryGloballyBlocked(const PrefService& prefs,
                               AutofillPolicyDataCategory category);
std::optional<ParsedPolicyEntry> ParsePolicyEntry(const base::Value& entry);
bool IsAutofillTypeBlockedByPolicyFromPref(const PrefService& prefs,
                                           const GURL& url,
                                           AutofillPolicyDataCategory category);
bool IsAutofillTypeDisabledByEnterprisePolicy(const PrefService& prefs,
                                               const GURL& url,
                                               AutofillPolicyDataCategory category);

}

#endif

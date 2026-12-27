#include "components/autofill/core/browser/permissions/autofill_policy_rules.h"

#include <algorithm>
#include <string>
#include <string_view>
#include <utility>

#include "base/containers/fixed_flat_map.h"
#include "base/containers/map_util.h"
#include "base/feature_list.h"
#include "base/values.h"
#include "components/autofill/core/common/autofill_features.h"
#include "components/autofill/core/common/autofill_prefs.h"
#include "components/prefs/pref_service.h"
#include "url/gurl.h"

namespace autofill::policy_rules {

bool IsCategoryGloballyBlocked(
    const PrefService& prefs,
    AutofillPolicyDataCategory category) {
  // Global / Legacy Policy Layer: Check if the category is disabled globally
  // (either by the user's settings toggles, or by legacy enterprise policies
  // like AutofillAddressEnabled / AutofillCreditCardEnabled). If so, it is
  // blocked for all URLs immediately.
  switch (category) {
    case AutofillPolicyDataCategory::kContactInfo:
      if (!prefs::IsAutofillProfileEnabled(&prefs)) {
        return true;
      }
      break;
    case AutofillPolicyDataCategory::kPayments:
      if (!prefs::IsAutofillPaymentMethodsEnabled(&prefs)) {
        return true;
      }
      break;
    case AutofillPolicyDataCategory::kIdentityDocs:
      // Due to the legacy AutofillAddressEnabled policy, if
      // AutofillAddressEnabled is disabled by an enterprise admin, identity
      // docs are also blocked by policy.
      if (prefs.IsManagedPreference(prefs::kAutofillProfileEnabled) &&
          !prefs.GetBoolean(prefs::kAutofillProfileEnabled)) {
        return true;
      }
      if (!prefs.GetBoolean(prefs::kAutofillAiIdentityEntitiesEnabled)) {
        return true;
      }
      break;
    case AutofillPolicyDataCategory::kTravel:
      // Due to the legacy AutofillAddressEnabled policy, if
      // AutofillAddressEnabled is disabled by an enterprise admin, travel
      // information is also blocked by policy.
      if (prefs.IsManagedPreference(prefs::kAutofillProfileEnabled) &&
          !prefs.GetBoolean(prefs::kAutofillProfileEnabled)) {
        return true;
      }
      if (!prefs.GetBoolean(prefs::kAutofillAiTravelEntitiesEnabled)) {
        return true;
      }
      break;
    case AutofillPolicyDataCategory::kShopping:
      if (!prefs.GetBoolean(prefs::kAutofillAiShoppingEntitiesEnabled)) {
        return true;
      }
      break;
  }
  return false;
}

// LINT.IfChange(AutofillPolicyDataCategory)
constexpr auto kCategoryByName =
    base::MakeFixedFlatMap<std::string_view,
                           AutofillPolicyDataCategory>({
        {prefs::kAutofillBlockedTypesContactInfoValue,
         AutofillPolicyDataCategory::kContactInfo},
        {prefs::kAutofillBlockedTypesPaymentsValue,
         AutofillPolicyDataCategory::kPayments},
        {prefs::kAutofillBlockedTypesIdentityDocsValue,
         AutofillPolicyDataCategory::kIdentityDocs},
        {prefs::kAutofillBlockedTypesTravelValue,
         AutofillPolicyDataCategory::kTravel},
        {prefs::kAutofillBlockedTypesShoppingValue,
         AutofillPolicyDataCategory::kShopping},
    });
// LINT.ThenChange(//components/autofill/core/browser/permissions/autofill_policy_data_category.h:AutofillPolicyDataCategory,//components/autofill/core/browser/permissions/autofill_policy_service_unittest.cc:AutofillPolicyDataCategory,//chrome/browser/resources/settings/autofill_page/policy_utils.ts:AutofillPolicyDataCategory)

// Parses a base::Value entry from the `kAutofillTypesBlocked` pref into a
// ParsedPolicyEntry. The schema of `entry` is expected to be a dict:
// {
//   "url_pattern": "<content settings pattern string>",
//   "blocked_types": ["contact_info", "payments", ...]
// }
// Returns std::nullopt if the entry doesn't match the schema or is invalid.
std::optional<ParsedPolicyEntry> ParsePolicyEntry(const base::Value& entry) {
  if (!entry.is_dict()) {
    return std::nullopt;
  }

  const base::DictValue& entry_dict = entry.GetDict();
  const std::string* pattern_str =
      entry_dict.FindString(prefs::kAutofillBlockedTypesUrlPatternKey);
  const base::ListValue* blocked_types =
      entry_dict.FindList(prefs::kAutofillBlockedTypesBlockedTypesKey);

  if (!pattern_str || !blocked_types) {
    return std::nullopt;
  }

  ContentSettingsPattern pattern =
      ContentSettingsPattern::FromString(*pattern_str);
  if (!pattern.IsValid()) {
    return std::nullopt;
  }

  DenseSet<AutofillPolicyDataCategory> categories;
  for (const base::Value& blocked_type : *blocked_types) {
    if (!blocked_type.is_string()) {
      continue;
    }
    const std::string_view type_str = blocked_type.GetString();
    if (type_str == prefs::kAutofillBlockedTypesAllValue) {
      categories.insert_all(
          DenseSet<AutofillPolicyDataCategory>::all());
    } else if (const auto* category =
                   base::FindOrNull(kCategoryByName, type_str)) {
      categories.insert(*category);
    }
  }
  return ParsedPolicyEntry{std::move(pattern), categories};
}

// Evaluates the given `policy_list` (from the `kAutofillTypesBlocked` pref)
// to check whether the given `category` is blocked for the specified `url`.
// If `url` is empty, this checks if the category is blocked globally via a
// wildcard pattern ("*").
static bool EvaluatePolicyList(const base::ListValue& policy_list,
                        const GURL& url,
                        AutofillPolicyDataCategory category) {
  return std::ranges::any_of(policy_list, [&](const base::Value& entry) {
    const std::optional<ParsedPolicyEntry> parsed_entry =
        ParsePolicyEntry(entry);
    if (!parsed_entry) {
      return false;
    }

    const bool matches_url =
        url.is_empty()
            ? (parsed_entry->pattern == ContentSettingsPattern::Wildcard())
            : parsed_entry->pattern.Matches(url);

    return matches_url && parsed_entry->categories.contains(category);
  });
}

bool IsAutofillTypeBlockedByPolicyFromPref(
    const PrefService& prefs,
    const GURL& url,
    AutofillPolicyDataCategory category) {
  if (IsCategoryGloballyBlocked(prefs, category)) {
    return true;
  }

  return IsAutofillTypeDisabledByEnterprisePolicy(prefs, url, category);
}

bool IsAutofillTypeDisabledByEnterprisePolicy(
    const PrefService& prefs,
    const GURL& url,
    AutofillPolicyDataCategory category) {
  if (!base::FeatureList::IsEnabled(
          features::kAutofillEnableAutofillSettingsEnterprisePolicy)) {
    return false;
  }

  // If the legacy AutofillAddressEnabled policy is disabled by the enterprise
  // admin, identity docs and travel are disabled as well.
  if ((category == AutofillPolicyDataCategory::kIdentityDocs ||
       category == AutofillPolicyDataCategory::kTravel) &&
      prefs.IsManagedPreference(prefs::kAutofillProfileEnabled) &&
      !prefs.GetBoolean(prefs::kAutofillProfileEnabled)) {
    return true;
  }

  const base::ListValue& policy_list =
      prefs.GetList(prefs::kAutofillTypesBlocked);
  return EvaluatePolicyList(policy_list, url, category);
}

}

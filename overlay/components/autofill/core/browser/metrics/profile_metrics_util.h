#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_METRICS_PROFILE_METRICS_UTIL_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_METRICS_PROFILE_METRICS_UTIL_H_

#include "base/containers/span.h"
#include "base/memory/raw_ptr.h"
#include "components/autofill/core/browser/data_model/addresses/autofill_profile.h"
#include "components/autofill/core/browser/field_types.h"

namespace autofill::autofill_metrics {

// Used to store `CalculateMinimalIncompatibleProfileWithTypeSets() ` result. It
// contains the `profile` that was being compared and a set of FieldTypes that
// had different values.
struct DifferingProfileWithTypeSet {
  const raw_ptr<const AutofillProfile> profile;
  const FieldTypeSet field_type_set;

  bool operator==(const DifferingProfileWithTypeSet& other) const = default;
};

// A superset of `AutofillProfile::RecordType` used for metrics. It breaks the
// kAccount RecordType further down into kAccountChrome and kAccountNonChrome:
// - kAccountChrome are addresses initially saved to the account by Chrome.
// - kAccountNonChrome are addresses initially saved to the account by another
//   integrator and made available to Chrome. Even if they are modified in
//   Chrome, they remain kAccountNonChrome for metrics purposes.
enum class AutofillProfileRecordTypeCategory {
  kLocalOrSyncable = 0,
  kAccountChrome = 1,
  kAccountNonChrome = 2,
  kAccountHome = 3,
  kAccountWork = 4,
  kAccountNameEmail = 5,
  kMaxValue = kAccountNameEmail
};

// Maps the `profile` to its category, depending on the profile's
// `record_type()` and `initial_creator()`.
AutofillProfileRecordTypeCategory GetCategoryOfProfile(
    const AutofillProfile& profile);

// Converts the `category` to the histogram-suffix used for resolving some
// metrics by category.
const char* GetProfileCategorySuffix(
    AutofillProfileRecordTypeCategory category);

// Converts the `record_type` to the histogram-suffix used for resolving some
// metrics by record type.
const char* GetProfileRecordTypeSuffix(AutofillProfile::RecordType record_type);

// Returns true if `profile` has at least 2 fields of the types
// `ADDRESS_HOME_CITY`, `ADDRESS_HOME_STATE`, `ADDRESS_HOME_STREET_ADDRESS` or
// `ADDRESS_HOME_ZIP` set.
bool IsPostalAddress(const AutofillProfile& profile);

// Given the result of `CalculateMinimalIncompatibleProfileWithTypeSets()`,
// returns the minimum number of fields whose removal makes `import_candidate` a
// duplicate of any entry in `existing_profiles`. Returns
// `std::numeric_limits<int>::max()` in case `min_incompatible_sets` is empty.
int GetDuplicationRank(
    base::span<const DifferingProfileWithTypeSet> min_incompatible_sets);


}

#endif

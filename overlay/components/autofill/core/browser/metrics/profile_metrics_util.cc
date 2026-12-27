#include "components/autofill/core/browser/metrics/profile_metrics_util.h"

#include <limits>

namespace autofill::autofill_metrics {

AutofillProfileRecordTypeCategory GetCategoryOfProfile(
    const AutofillProfile& profile) {
  switch (profile.record_type()) {
    case AutofillProfile::RecordType::kLocalOrSyncable:
      return AutofillProfileRecordTypeCategory::kLocalOrSyncable;
    case AutofillProfile::RecordType::kAccount:
      return profile.initial_creator_id() ==
                     AutofillProfile::kInitialCreatorChrome
                 ? AutofillProfileRecordTypeCategory::kAccountChrome
                 : AutofillProfileRecordTypeCategory::kAccountNonChrome;
    case AutofillProfile::RecordType::kAccountHome:
      return AutofillProfileRecordTypeCategory::kAccountHome;
    case AutofillProfile::RecordType::kAccountWork:
      return AutofillProfileRecordTypeCategory::kAccountWork;
    case AutofillProfile::RecordType::kAccountNameEmail:
      return AutofillProfileRecordTypeCategory::kAccountNameEmail;
  }
}

const char* GetProfileCategorySuffix(
    AutofillProfileRecordTypeCategory category) {
  switch (category) {
    case AutofillProfileRecordTypeCategory::kLocalOrSyncable:
      return "Legacy";
    case AutofillProfileRecordTypeCategory::kAccountChrome:
      return "AccountChrome";
    case AutofillProfileRecordTypeCategory::kAccountNonChrome:
      return "AccountNonChrome";
    case AutofillProfileRecordTypeCategory::kAccountHome:
      return "AccountHome";
    case AutofillProfileRecordTypeCategory::kAccountWork:
      return "AccountWork";
    case AutofillProfileRecordTypeCategory::kAccountNameEmail:
      return "AccountNameEmail";
  }
}

const char* GetProfileRecordTypeSuffix(
    AutofillProfile::RecordType record_type) {
  // LINT.IfChange(ProfileRecordTypeSuffix)
  using RecordType = AutofillProfile::RecordType;
  switch (record_type) {
    case RecordType::kLocalOrSyncable:
      return "LocalOrSyncable";
    case RecordType::kAccount:
      return "Account";
    case RecordType::kAccountHome:
      return "AccountHome";
    case RecordType::kAccountWork:
      return "AccountWork";
    case RecordType::kAccountNameEmail:
      return "AccountNameEmail";
  }
  // LINT.ThenChange(/tools/metrics/histograms/metadata/autofill/histograms.xml:ProfileRecordTypeSuffix)
}

bool IsPostalAddress(const AutofillProfile& profile) {
  static constexpr FieldTypeSet kPostalAddressFieldTypes = {
      ADDRESS_HOME_CITY, ADDRESS_HOME_STATE, ADDRESS_HOME_STREET_ADDRESS,
      ADDRESS_HOME_ZIP};
  int number_of_set_fields = 0;
  for (FieldType type : kPostalAddressFieldTypes) {
    if (!profile.GetRawInfo(type).empty()) {
      number_of_set_fields++;
    }
  }
  return number_of_set_fields >= 2;
}

int GetDuplicationRank(
    base::span<const DifferingProfileWithTypeSet> min_incompatible_sets) {
  // All elements of `min_incompatible_sets` have the same size.
  return min_incompatible_sets.empty()
             ? std::numeric_limits<int>::max()
             : min_incompatible_sets.back().field_type_set.size();
}

}

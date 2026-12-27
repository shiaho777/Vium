#include "components/autofill/core/browser/data_quality/addresses/profile_token_quality.h"

#include <algorithm>
#include <memory>
#include <set>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

#include "base/check.h"
#include "base/i18n/language_tag.h"
#include "base/strings/levenshtein_distance.h"
#include "base/strings/string_util.h"
#include "components/autofill/core/browser/autofill_field.h"
#include "components/autofill/core/browser/data_manager/addresses/address_data_manager.h"
#include "components/autofill/core/browser/data_model/addresses/autofill_profile.h"
#include "components/autofill/core/browser/field_type_util.h"
#include "components/autofill/core/browser/form_structure.h"
#include "components/autofill/core/browser/metrics/profile_token_quality_metrics.h"
#include "components/autofill/core/common/autofill_l10n_util.h"

namespace autofill {
namespace {

using ObservationType = ProfileTokenQuality::ObservationType;

// Computes the `ObservationType` if a field of the given `type` was autofilled
// with the `profile`, but the autofilled value was edited to `edited_value`
// after filling.
ObservationType GetObservationTypeForEditedField(
    FieldType type,
    std::u16string_view edited_value,
    const AutofillProfile& profile,
    const std::vector<const AutofillProfile*>& other_profiles,
    const base::i18n::LanguageTag& app_locale) {
  if (edited_value.empty()) {
    return ObservationType::kEditedValueCleared;
  }

  if (base::LevenshteinDistance(
          base::ToLowerASCII(profile.GetInfo(type, app_locale)),
          base::ToLowerASCII(edited_value),
          ProfileTokenQuality::kMaximumLevenshteinDistance) <=
      ProfileTokenQuality::kMaximumLevenshteinDistance) {
    return ObservationType::kEditedToSimilarValue;
  }

  // Returns true if the `current_field_value` case-insensitively equals the
  // value of the `profile` for any of the `types`.
  auto matches = [&](FieldTypeSet types, const AutofillProfile& profile) {
    const l10n::CaseInsensitiveCompare compare;
    return std::ranges::any_of(types, [&](FieldType type) {
      return profile.HasInfo(type) &&
             compare.StringsEqual(edited_value,
                                  profile.GetInfo(type, app_locale));
    });
  };

  // Returns all supported types of the `profile` except for `type`.
  auto other_types = [&](const AutofillProfile& profile) {
    FieldTypeSet other_types = profile.GetSupportedTypes();
    other_types.erase(type);
    return other_types;
  };

  if (matches(other_types(profile), profile)) {
    return ObservationType::kEditedToDifferentTokenOfSameProfile;
  }

  if (std::ranges::any_of(
          other_profiles, [&](const AutofillProfile* other_profile) {
            return matches(other_types(*other_profile), *other_profile);
          })) {
    return ObservationType::kEditedToDifferentTokenOfOtherProfile;
  }

  if (std::ranges::any_of(other_profiles,
                          [&](const AutofillProfile* other_profile) {
                            return matches({type}, *other_profile);
                          })) {
    return ObservationType::kEditedToSameTokenOfOtherProfile;
  }

  return ObservationType::kEditedFallback;
}

}

bool ProfileTokenQuality::AddObservationsForFilledForm(
    const FormStructure& form_structure,
    const AddressDataManager& adm) {
  std::vector<const AutofillProfile*> other_profiles = adm.GetProfiles();
  std::erase_if(other_profiles, [&](const AutofillProfile* p) {
    return p->guid() == profile_->guid();
  });

  const FieldTypeSet supported_types = profile_->GetSupportedTypes();
  std::vector<std::pair<FieldType, Observation>> possible_observations;
  for (size_t i = 0; i < form_structure.field_count(); ++i) {
    const AutofillField& field = *form_structure.field(i);
    if (field.autofill_source_profile_guid() != profile_->guid()) {
      // The field was not autofilled or autofilled with a different profile.
      continue;
    }
    if (!field.autofilled_type()) {
      // TODO(crbug.com/311604770): Field-by-field filling doesn't support
      // `autofilled_type()`.
      continue;
    }

    const FieldType stored_type =
        profile_->GetStorableTypeOf(*field.autofilled_type());
    if (!supported_types.contains(stored_type)) {
      // If the user changed the country of their profile before submission, the
      // type might not be supported anymore.
      continue;
    }

    const FormSignatureHash hash =
        GetFormSignatureHash(form_structure.form_signature());
    if (auto observations = observations_.find(stored_type);
        observations != observations_.end() &&
        std::ranges::contains(
            observations->second, hash,
            [](const Observation& o) { return o.form_hash; })) {
      // An observation for the `stored_type` and `hash` was already collected.
      continue;
    }

    // If the field has a selected option, we give precedence to the option's
    // text over its value because the user-visible text is likely more
    // meaningful. Currently, only <select> elements may have a selected option.
    std::u16string value = field.value_for_import();
    possible_observations.emplace_back(
        stored_type,
        Observation{.type = std::to_underlying(GetObservationTypeFromField(
                        field, value, other_profiles, adm.app_locale())),
                    .form_hash = hash});
  }
  return AddSubsetOfObservations(std::move(possible_observations)) > 0;
}

// static
void ProfileTokenQuality::SaveObservationsForFilledFormForAllSubmittedProfiles(
    const FormStructure& form_structure,
    AddressDataManager& adm) {
  std::set<std::string> guids_seen;
  for (const std::unique_ptr<AutofillField>& field : form_structure) {
    if (!field->autofill_source_profile_guid() ||
        !guids_seen.insert(*field->autofill_source_profile_guid()).second) {
      // The field was not autofilled or observations were already collected
      // for the profile that was used to autofill the field.
      continue;
    }
    const AutofillProfile* profile =
        adm.GetProfileByGUID(*field->autofill_source_profile_guid());
    if (!profile) {
      continue;
    }
    AutofillProfile updatable_profile = *profile;
    if (updatable_profile.token_quality().AddObservationsForFilledForm(
            form_structure, adm)) {
      adm.UpdateProfile(updatable_profile);
    }
  }

  autofill_metrics::LogProfileTokenQualityScoreMetric(form_structure, adm);
}

ObservationType ProfileTokenQuality::GetObservationTypeFromField(
    const AutofillField& field,
    std::u16string_view current_field_value,
    const std::vector<const AutofillProfile*>& other_profiles,
    const base::i18n::LanguageTag& app_locale) const {
  CHECK(field.autofill_source_profile_guid() == profile_->guid());
  DCHECK(!std::ranges::contains(
      other_profiles, profile_->guid(),
      [](const AutofillProfile* p) { return p->guid(); }));

  const FieldType type = field.Type().GetAddressType();
  if (field.last_modifier() == FieldModifier::kAutofill) {
    // The filled value was accepted without editing.
    return AutofillProfile::kDatabaseStoredTypes.contains(type)
               ? ObservationType::kAccepted
               : ObservationType::kPartiallyAccepted;
  }

  // Since the `autofill_source_profile_guid()` is set and the field is not
  // autofilled anymore, it must have been previously autofilled.
  return GetObservationTypeForEditedField(type, current_field_value, *profile_,
                                          other_profiles, app_locale);
}

}

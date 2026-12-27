#include "components/autofill/core/browser/metrics/profile_token_quality_metrics.h"

#include <stdint.h>

#include <memory>
#include <optional>
#include <vector>

#include "base/check_op.h"
#include "base/metrics/histogram_functions.h"
#include "components/autofill/core/browser/autofill_field.h"
#include "components/autofill/core/browser/data_manager/addresses/address_data_manager.h"
#include "components/autofill/core/browser/data_model/addresses/autofill_profile.h"
#include "components/autofill/core/browser/data_quality/addresses/profile_token_quality.h"
#include "components/autofill/core/browser/form_structure.h"

namespace autofill::autofill_metrics {

namespace internal {

FieldTypeSet GetMetricRelevantTypes(const AutofillProfile& profile);
size_t CalculateQualityScore(
    const std::vector<ProfileTokenQuality::ObservationType>& observations);

}

namespace {

using internal::GetMetricRelevantTypes;
using internal::CalculateQualityScore;
using ObservationType = ProfileTokenQuality::ObservationType;

// This function encodes the integer value of `field_type`, `quality_score` and
// `n_observations` into a 16 bit integer. The lower four
// bits are used to encode `n_observations`, the following 4 bits for
// `quality_score` and the higher 8 bits are used to encode the field type.
std::optional<int> GetQualityScoreBucket(
    FieldType field_type,
    const std::vector<ObservationType>& observations) {
  static_assert(FieldType::MAX_VALID_FIELD_TYPE <= (UINT16_MAX >> 8),
                "Autofill::FieldType value needs more than 8 bits.");
  static_assert(
      ProfileTokenQuality::kMaxObservationsPerToken <= (UINT16_MAX >> 12),
      "ProfileTokenQuality::kMaxObservationsPerToken needs more than 4 bits.");
  size_t quality_score = CalculateQualityScore(observations);
  CHECK_LE(quality_score, 10UL);
  size_t n_observations = observations.size();
  if (n_observations < 1 || n_observations > 10) {
    return std::nullopt;
  }
  return (field_type << 8) | (static_cast<int>(quality_score) << 4) |
         static_cast<int>(n_observations);
}

}

void LogProfileTokenQualityScoreMetric(const FormStructure& form,
                                       const AddressDataManager& adm) {
  for (const std::unique_ptr<AutofillField>& field : form) {
    if (!field->autofill_source_profile_guid()) {
      // The field was not autofilled.
      continue;
    }
    if (const AutofillProfile* profile =
            adm.GetProfileByGUID(*field->autofill_source_profile_guid())) {
      FieldTypeSet relevant_types = GetMetricRelevantTypes(*profile);
      FieldType field_type = field->Type().GetAddressType();
      if (!relevant_types.contains(field_type)) {
        continue;
      }
      std::vector<ObservationType> observations =
          profile->token_quality().GetObservationTypesForFieldType(field_type);
      if (observations.size() == 0) {
        continue;
      }
      std::optional<int> bucket =
          GetQualityScoreBucket(field_type, observations);
      if (bucket) {
        base::UmaHistogramSparse("Autofill.ProfileTokenQualityScore", *bucket);
      }
    }
  }
}

}

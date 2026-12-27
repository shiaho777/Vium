#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_INTEGRATORS_AUTOFILL_AI_METRICS_ENTITY_STORAGE_METRICS_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_INTEGRATORS_AUTOFILL_AI_METRICS_ENTITY_STORAGE_METRICS_H_

#include <stddef.h>

#include <optional>
#include <string_view>

#include "base/containers/flat_map.h"
#include "base/containers/span.h"
#include "components/autofill/core/browser/data_model/autofill_ai/entity_instance.h"
#include "components/autofill/core/browser/data_model/autofill_ai/entity_type.h"

namespace autofill {

// LINT.IfChange(AutofillAiPersonalContextDeduplicationAgainstRecordType)
// The record type of the entity that a Personal Context entity is
// deduplicated against. Logged to UMA.
enum class PersonalContextDeduplicationAgainstRecordType {
  kLocal = 0,
  kServerWallet = 1,
  // The Personal Context entity is not a duplicate of any entity of a
  // different record type.
  kNotDeduplicated = 2,
  kMaxValue = kNotDeduplicated,
};
// LINT.ThenChange(//tools/metrics/histograms/metadata/autofill/enums.xml:AutofillAiPersonalContextDeduplicationAgainstRecordType)

// LINT.IfChange(AutofillAiPersonalContextPrefetchEntityFunnelOutcome)
// Represents the stage at which an entity received from Personal Context during
// Ambient Autofill prefetch is dropped, or `kPassed` if it passes all stages.
// Logged to UMA.
enum class PersonalContextPrefetchEntityFunnelOutcome {
  // The entity cannot be converted into an `EntityInstance`, e.g. because it
  // cannot be decrypted or its entity type is unknown.
  kParsingFailed = 0,
  // The entity does not satisfy the requirements of Ambient Autofill, e.g.
  // because it is missing required attributes, has expired or is of a type that
  // was not requested.
  kInvalid = 1,
  // The entity is suppressed by the user.
  kSuppressed = 2,
  // The entity is a duplicate of a local or Wallet entity.
  kDeduplicated = 3,
  // The entity passes all stages.
  kPassed = 4,
  kMaxValue = kPassed,
};
// LINT.ThenChange(//tools/metrics/histograms/metadata/autofill/enums.xml:AutofillAiPersonalContextPrefetchEntityFunnelOutcome)

// Logs whether the account capability requiring equally weighted buttons for
// private passes is unknown when checking import permissions.
void LogPrivatePassEquallyWeightedButtonsCapabilityUnknown(
    bool capability_unknown);

void LogLocalEntitiesDeduplicationMetrics(
    const base::flat_map<EntityType, size_t>&
        local_entities_considered_for_deduplication_per_type,
    const base::flat_map<EntityType, size_t>&
        local_entities_deduplicated_per_type);

void LogStoredEntitiesCount(base::span<const EntityInstance> entities);

void LogEntityDeletedFromSettings(EntityType type,
                                  EntityInstance::RecordType record_type);

void LogEntityUpdatedFromSettings(EntityType type,
                                  EntityInstance::RecordType record_type);

void LogEntityAddedFromSettings(EntityType type,
                                EntityInstance::RecordType record_type);

std::string_view EntityTypeToMetricsString(EntityType type);

std::string_view EntityRecordTypeToMetricsString(
    EntityInstance::RecordType record_type);

// Logs the record type of the entity that a Personal Context entity of `type`
// is deduplicated against, or that it is not deduplicated if `record_type` is
// `std::nullopt`.
void LogPersonalContextDeduplicationAgainstRecordType(
    EntityType type,
    std::optional<EntityInstance::RecordType> record_type);

// Logs the `outcome` of an entity received from Personal Context during Ambient
// Autofill prefetch. The per-type histogram is only logged if the `type` is
// known, which is not the case if the entity cannot be parsed.
void LogPersonalContextPrefetchEntityFunnelOutcome(
    std::optional<EntityType> type,
    PersonalContextPrefetchEntityFunnelOutcome outcome);

}

#endif

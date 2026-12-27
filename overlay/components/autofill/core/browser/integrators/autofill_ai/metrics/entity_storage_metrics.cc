#include "components/autofill/core/browser/integrators/autofill_ai/metrics/entity_storage_metrics.h"

#include <array>
#include <utility>

#include "base/metrics/histogram_functions.h"
#include "base/notreached.h"
#include "base/strings/strcat.h"
#include "components/autofill/core/browser/data_model/autofill_ai/entity_type_names.h"
#include "components/autofill/core/common/dense_set.h"

namespace autofill {
namespace {

constexpr std::string_view
    kNumberOfEntitiesConsideredForDeduplicationHistogramName =
        "Autofill.Ai.Deduplication.NumberOfLocalEntitiesConsidered";

constexpr std::string_view kNumberOfEntitiesDedupedHistogramName =
    "Autofill.Ai.Deduplication.NumberOfLocalEntitiesDeduped";

}

void LogPrivatePassEquallyWeightedButtonsCapabilityUnknown(
    bool capability_unknown) {
  base::UmaHistogramBoolean(
      "Autofill.Ai.Import.CapabilityUnknown.EquallyWeightedButtons",
      capability_unknown);
}

void LogLocalEntitiesDeduplicationMetrics(
    const base::flat_map<EntityType, size_t>&
        local_entities_considered_for_deduplication_per_type,
    const base::flat_map<EntityType, size_t>&
        local_entities_deduplicated_per_type) {
  size_t n_total_entities_considered = 0;
  size_t n_total_entities_removed = 0;

  for (auto const [type, count] :
       local_entities_considered_for_deduplication_per_type) {
    if (count < 2) {
      continue;
    }
    n_total_entities_considered += count;
    base::UmaHistogramCounts100(
        base::StrCat({kNumberOfEntitiesConsideredForDeduplicationHistogramName,
                      ".",
                      {EntityTypeToMetricsString(type)}}),
        count);

    auto it = local_entities_deduplicated_per_type.find(type);
    const size_t n_removed_for_entity =
        (it != local_entities_deduplicated_per_type.end() ? it->second : 0);
    n_total_entities_removed += n_removed_for_entity;

    base::UmaHistogramCounts100(
        base::StrCat({kNumberOfEntitiesDedupedHistogramName, ".",
                      EntityTypeToMetricsString(type)}),
        n_removed_for_entity);
  }

  base::UmaHistogramCounts100(
      base::StrCat({kNumberOfEntitiesConsideredForDeduplicationHistogramName,
                    ".AllEntities"}),
      n_total_entities_considered);
  base::UmaHistogramCounts100(
      base::StrCat({kNumberOfEntitiesDedupedHistogramName, ".AllEntities"}),
      n_total_entities_removed);
}

void LogStoredEntitiesCount(base::span<const EntityInstance> entities) {
  static constexpr std::string_view kHistogramPrefix =
      "Autofill.Ai.StoredEntitiesCount";
  std::array<
      std::array<size_t,
                 std::to_underlying(EntityInstance::RecordType::kMaxValue) + 1>,
      std::to_underlying(EntityTypeName::kMaxValue) + 1>
      counts = {};
  for (const EntityInstance& entity : entities) {
    ++counts[std::to_underlying(entity.type().name())]
            [std::to_underlying(entity.record_type())];
  }

  for (const EntityType entity_type : DenseSet<EntityType>::all()) {
    size_t total_count = 0;
    for (const EntityInstance::RecordType record_type :
         DenseSet<EntityInstance::RecordType>::all()) {
      const size_t count = counts[std::to_underlying(entity_type.name())]
                                 [std::to_underlying(record_type)];
      total_count += count;
      base::UmaHistogramCounts1000(
          base::StrCat({kHistogramPrefix, ".",
                        EntityTypeToMetricsString(entity_type), ".",
                        EntityRecordTypeToMetricsString(record_type)}),
          count);
    }
    base::UmaHistogramCounts1000(
        base::StrCat(
            {kHistogramPrefix, ".", EntityTypeToMetricsString(entity_type)}),
        total_count);
  }
}

void LogEntityDeletedFromSettings(EntityType type,
                                  EntityInstance::RecordType record_type) {
  static constexpr std::string_view kHistogramPrefix =
      "Autofill.Ai.EntityDeletedFromSettings";
  const std::string_view type_string = EntityTypeToMetricsString(type);
  const std::string_view record_type_string =
      EntityRecordTypeToMetricsString(record_type);
  base::UmaHistogramEnumeration(
      base::StrCat(
          {kHistogramPrefix, ".", type_string, ".", record_type_string}),
      type.name());
  base::UmaHistogramEnumeration(
      base::StrCat({kHistogramPrefix, ".", record_type_string}), type.name());
  base::UmaHistogramEnumeration(
      base::StrCat({kHistogramPrefix, ".", type_string}), type.name());
  base::UmaHistogramEnumeration(kHistogramPrefix, type.name());
}

void LogEntityUpdatedFromSettings(EntityType type,
                                  EntityInstance::RecordType record_type) {
  static constexpr std::string_view kHistogramPrefix =
      "Autofill.Ai.EntityUpdatedFromSettings";
  const std::string_view type_string = EntityTypeToMetricsString(type);
  const std::string_view record_type_string =
      EntityRecordTypeToMetricsString(record_type);
  base::UmaHistogramEnumeration(
      base::StrCat(
          {kHistogramPrefix, ".", type_string, ".", record_type_string}),
      type.name());
  base::UmaHistogramEnumeration(
      base::StrCat({kHistogramPrefix, ".", record_type_string}), type.name());
  base::UmaHistogramEnumeration(
      base::StrCat({kHistogramPrefix, ".", type_string}), type.name());
  base::UmaHistogramEnumeration(kHistogramPrefix, type.name());
}

void LogEntityAddedFromSettings(EntityType type,
                                EntityInstance::RecordType record_type) {
  static constexpr std::string_view kHistogramPrefix =
      "Autofill.Ai.EntityAddedFromSettings";
  const std::string_view type_string = EntityTypeToMetricsString(type);
  const std::string_view record_type_string =
      EntityRecordTypeToMetricsString(record_type);
  base::UmaHistogramEnumeration(
      base::StrCat(
          {kHistogramPrefix, ".", type_string, ".", record_type_string}),
      type.name());
  base::UmaHistogramEnumeration(
      base::StrCat({kHistogramPrefix, ".", record_type_string}), type.name());
  base::UmaHistogramEnumeration(
      base::StrCat({kHistogramPrefix, ".", type_string}), type.name());
  base::UmaHistogramEnumeration(kHistogramPrefix, type.name());
}

std::string_view EntityTypeToMetricsString(EntityType type) {
  switch (type.name()) {
    case EntityTypeName::kPassport:
      return "Passport";
    case EntityTypeName::kDriversLicense:
      return "DriversLicense";
    case EntityTypeName::kVehicle:
      return "Vehicle";
    case EntityTypeName::kNationalIdCard:
      return "NationalIdCard";
    case EntityTypeName::kKnownTravelerNumber:
      return "KnownTravelerNumber";
    case EntityTypeName::kRedressNumber:
      return "RedressNumber";
    case EntityTypeName::kFlightReservation:
      return "FlightReservation";
    case EntityTypeName::kOrder:
      return "Order";
    case EntityTypeName::kShipment:
      return "Shipment";
  }
  NOTREACHED();
}

std::string_view EntityRecordTypeToMetricsString(
    EntityInstance::RecordType record_type) {
  switch (record_type) {
    case EntityInstance::RecordType::kLocal:
      return "Local";
    case EntityInstance::RecordType::kServerWallet:
      return "ServerWallet";
    case EntityInstance::RecordType::kPersonalContext:
      return "PersonalContext";
  }
  NOTREACHED();
}

void LogPersonalContextDeduplicationAgainstRecordType(
    EntityType type,
    std::optional<EntityInstance::RecordType> record_type) {
  PersonalContextDeduplicationAgainstRecordType sample =
      PersonalContextDeduplicationAgainstRecordType::kNotDeduplicated;
  if (record_type) {
    switch (*record_type) {
      case EntityInstance::RecordType::kLocal:
        sample = PersonalContextDeduplicationAgainstRecordType::kLocal;
        break;
      case EntityInstance::RecordType::kServerWallet:
        sample = PersonalContextDeduplicationAgainstRecordType::kServerWallet;
        break;
      case EntityInstance::RecordType::kPersonalContext:
        // Personal Context entities are not deduplicated against each other.
        NOTREACHED();
    }
  }
  base::UmaHistogramEnumeration(
      "Autofill.Ai.PersonalContext.Deduplication.AgainstRecordType", sample);
  base::UmaHistogramEnumeration(
      base::StrCat(
          {"Autofill.Ai.PersonalContext.Deduplication.AgainstRecordType.",
           EntityTypeToMetricsString(type)}),
      sample);
}

void LogPersonalContextPrefetchEntityFunnelOutcome(
    std::optional<EntityType> type,
    PersonalContextPrefetchEntityFunnelOutcome outcome) {
  base::UmaHistogramEnumeration(
      "Autofill.Ai.PersonalContext.Prefetch.EntityFunnel", outcome);
  if (type) {
    base::UmaHistogramEnumeration(
        base::StrCat({"Autofill.Ai.PersonalContext.Prefetch.EntityFunnel.",
                      EntityTypeToMetricsString(*type)}),
        outcome);
  }
}

}

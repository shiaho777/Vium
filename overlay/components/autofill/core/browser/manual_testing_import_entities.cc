#include "components/autofill/core/browser/manual_testing_import.h"

#include "base/command_line.h"
#include "base/functional/bind.h"
#include "base/task/thread_pool.h"
#include "components/autofill/core/browser/data_manager/autofill_ai/entity_data_manager.h"
#include "components/autofill/core/browser/manual_testing_import_data.h"

namespace autofill {
namespace {

using manual_import::AutofillImportData;
using manual_import::LoadDataFromFile;
using manual_import::LoadDataFromJSONContent;

// Sets all of the `edm`'s entities if the `edm` still exists.
void SetDataForEDM(base::WeakPtr<EntityDataManager> edm,
                   std::optional<AutofillImportData> import_data) {
  if (!import_data.has_value() || !import_data->entities.has_value()) {
    return;
  }
  if (edm == nullptr) {
    return;
  }
  if (!import_data->entities->empty()) {
    std::vector<EntityInstance> personal_context_entities;
    for (const EntityInstance& entity : *import_data->entities) {
      switch (entity.record_type()) {
        case EntityInstance::RecordType::kLocal:
        case EntityInstance::RecordType::kServerWallet:
          edm->AddOrUpdateEntityInstance(entity);
          break;
        case EntityInstance::RecordType::kPersonalContext:
          personal_context_entities.emplace_back(entity);
          break;
      }
    }
    edm->SetPersonalContextEntitiesForTesting(
        std::move(personal_context_entities));
  }
}

}

void MaybeImportEntitiesForTesting(base::WeakPtr<EntityDataManager> edm) {
  const auto* kCommandLine = base::CommandLine::ForCurrentProcess();
  if (kCommandLine->HasSwitch(kManualFileImportForTestingFlag)) {
    base::ThreadPool::PostTaskAndReplyWithResult(
        FROM_HERE, {base::TaskPriority::BEST_EFFORT, base::MayBlock()},
        base::BindOnce(&LoadDataFromFile, kCommandLine->GetSwitchValuePath(
                                              kManualFileImportForTestingFlag)),
        base::BindOnce(&SetDataForEDM, edm));
  } else if (kCommandLine->HasSwitch(kManualContentImportForTestingFlag)) {
    SetDataForEDM(edm,
                  LoadDataFromJSONContent(kCommandLine->GetSwitchValueASCII(
                      kManualContentImportForTestingFlag)));
  }
}

}

#include "components/sync/service/sync_service.h"

#include "components/sync/engine/cycle/sync_cycle_snapshot.h"

namespace syncer {

bool SyncService::HasCompletedSyncCycle() const {
  // Stats on the last Sync cycle are only available in internal "for debugging"
  // information. Better to access that here than making clients do it.
  return GetLastCycleSnapshotForDebugging().is_initialized();
}

}

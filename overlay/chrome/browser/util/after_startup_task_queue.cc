#include "chrome/browser/util/after_startup_task_queue.h"

#include <utility>

#include "base/check.h"
#include "base/containers/circular_deque.h"
#include "base/functional/bind.h"
#include "base/location.h"
#include "base/metrics/histogram_functions.h"
#include "base/no_destructor.h"
#include "base/process/process.h"
#include "base/synchronization/atomic_flag.h"
#include "base/synchronization/lock.h"
#include "base/task/sequenced_task_runner.h"
#include "base/time/time.h"
#include "base/trace_event/trace_event.h"
#include "build/build_config.h"
#include "chrome/browser/after_startup_task_utils.h"

namespace chrome_startup {
namespace {

struct DeferredTask {
  base::Location from_here;
  scoped_refptr<base::SequencedTaskRunner> destination;
  base::OnceClosure callback;
};

struct StartupTaskState {
  base::Lock lock;
  base::AtomicFlag complete;
  base::circular_deque<DeferredTask> tasks GUARDED_BY(lock);
};

StartupTaskState& GetState() {
  static base::NoDestructor<StartupTaskState> state;
  return *state;
}

void RunTask(DeferredTask task) {
  CHECK(task.destination->RunsTasksInCurrentSequence(),
        base::NotFatalUntil::M162);
  std::move(task.callback).Run();
}

}

bool IsComplete() {
  return GetState().complete.IsSet();
}

void MarkComplete(StartupIsCompleteReason reason, size_t browser_count) {
  auto& state = GetState();
  base::circular_deque<DeferredTask> tasks;
  {
    base::AutoLock lock(state.lock);
    if (state.complete.IsSet()) {
      return;
    }
    TRACE_EVENT_INSTANT1("startup", "Startup.StartupComplete",
                         TRACE_EVENT_SCOPE_GLOBAL, "BrowserCount",
                         browser_count);
    state.complete.Set();
    tasks.swap(state.tasks);
  }

  base::UmaHistogramEnumeration("Startup.BrowserStartupCompleteReason", reason);
#if BUILDFLAG(IS_MAC) || BUILDFLAG(IS_WIN) || BUILDFLAG(IS_LINUX) || \
    BUILDFLAG(IS_CHROMEOS)
  const base::Time process_creation_time =
      base::Process::Current().CreationTime();
  if (!process_creation_time.is_null()) {
    base::UmaHistogramLongTimes("Startup.AfterStartupTaskDelayedUntilTime",
                                base::Time::Now() - process_creation_time);
  }
#endif

  for (auto& task : tasks) {
    auto destination = task.destination;
    auto from_here = task.from_here;
    destination->PostTask(from_here, base::BindOnce(&RunTask, std::move(task)));
  }
}

void PostTask(const base::Location& from_here,
              const scoped_refptr<base::SequencedTaskRunner>& destination,
              base::OnceClosure task) {
  CHECK(task);
  auto& state = GetState();
  {
    base::AutoLock lock(state.lock);
    if (!state.complete.IsSet()) {
      state.tasks.push_back({from_here, destination, std::move(task)});
      return;
    }
  }
  destination->PostTask(from_here, std::move(task));
}

bool ResetForTesting() {
  auto& state = GetState();
  base::AutoLock lock(state.lock);
  CHECK(state.tasks.empty(), base::NotFatalUntil::M162);
  if (!state.complete.IsSet()) {
    return false;
  }
  state.complete.UnsafeResetForTesting();
  return true;
}

}

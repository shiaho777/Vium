#include "chrome/browser/after_startup_task_utils.h"

#include <utility>

#include "base/check.h"
#include "base/functional/bind.h"
#include "base/functional/callback.h"
#include "base/task/single_thread_task_runner.h"
#include "chrome/browser/util/after_startup_task_queue.h"

namespace {

bool g_is_monitoring_started = false;

}

void AfterStartupTaskUtils::BeginMonitoringStartupCompletion() {
  CHECK(!g_is_monitoring_started);
  FinishStartupRegistration(nullptr);
}

void AfterStartupTaskUtils::BeginMonitoringStartupCompletionForTesting(
    performance_manager::Graph*) {
  if (!g_is_monitoring_started) {
    FinishStartupRegistration(nullptr);
  }
}

void AfterStartupTaskUtils::FinishStartupRegistration(
    performance_manager::Graph*) {
  g_is_monitoring_started = true;
  base::SingleThreadTaskRunner::GetCurrentDefault()->PostDelayedTask(
      FROM_HERE,
      base::BindOnce(&AfterStartupTaskUtils::SetBrowserStartupIsComplete,
                     StartupIsCompleteReason::kFailsafeTimeout),
      GetFailsafeTimeout());
}

void AfterStartupTaskUtils::PostTask(
    const base::Location& from_here,
    const scoped_refptr<base::SequencedTaskRunner>& destination_runner,
    base::OnceClosure task) {
  chrome_startup::PostTask(from_here, destination_runner, std::move(task));
}

void AfterStartupTaskUtils::SetBrowserStartupIsCompleteForTesting(
    StartupIsCompleteReason reason) {
  SetBrowserStartupIsComplete(reason);
}

void AfterStartupTaskUtils::SetBrowserStartupIsComplete(
    StartupIsCompleteReason reason) {
  chrome_startup::MarkComplete(reason, 0);
}

bool AfterStartupTaskUtils::IsBrowserStartupComplete() {
  return chrome_startup::IsComplete();
}

void AfterStartupTaskUtils::UnsafeResetForTesting() {
  if (chrome_startup::ResetForTesting()) {
    g_is_monitoring_started = false;
  }
}

base::TimeDelta AfterStartupTaskUtils::GetFailsafeTimeout() {
  return base::Minutes(3);
}

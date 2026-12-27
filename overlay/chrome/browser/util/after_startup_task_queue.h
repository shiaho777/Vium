#ifndef CHROME_BROWSER_UTIL_AFTER_STARTUP_TASK_QUEUE_H_
#define CHROME_BROWSER_UTIL_AFTER_STARTUP_TASK_QUEUE_H_

#include <cstddef>

#include "base/functional/callback_forward.h"
#include "base/memory/scoped_refptr.h"

enum class StartupIsCompleteReason;

namespace base {
class Location;
class SequencedTaskRunner;
}

namespace chrome_startup {

bool IsComplete();
void MarkComplete(StartupIsCompleteReason reason, size_t browser_count);
void PostTask(const base::Location& from_here,
              const scoped_refptr<base::SequencedTaskRunner>& destination,
              base::OnceClosure task);
bool ResetForTesting();

}

#endif

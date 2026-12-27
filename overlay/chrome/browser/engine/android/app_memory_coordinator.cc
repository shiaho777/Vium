#include "chrome/browser/engine/android/app_memory_coordinator.h"

#include <cstdint>
#include <string_view>

#include "base/android/jni_android.h"
#include "base/android/memory_pressure_listener_android.h"
#include "base/callback_list.h"
#include "base/functional/bind.h"
#include "base/memory/memory_pressure_level.h"
#include "base/memory_coordinator/memory_consumer.h"
#include "base/memory_coordinator/memory_consumer_registry.h"
#include "base/memory_coordinator/memory_limit.h"
#include "base/memory_coordinator/memory_pressure_source.h"
#include "base/memory_coordinator/traits.h"
#include "base/no_destructor.h"
#include "base/notreached.h"
#include "base/observer_list.h"
#include "base/task/bind_post_task.h"

namespace vium {
namespace {

base::MemoryLimit GetMemoryLimit(base::MemoryPressureLevel pressure) {
  switch (pressure) {
    case base::MEMORY_PRESSURE_LEVEL_NONE:
      return base::MemoryLimit::NoPressureThreshold();
    case base::MEMORY_PRESSURE_LEVEL_MODERATE:
      return base::MemoryLimit::ModeratePressureThreshold();
    case base::MEMORY_PRESSURE_LEVEL_CRITICAL:
      return base::MemoryLimit::CriticalPressureThreshold();
  }
  NOTREACHED();
}

class ApplicationMemoryRegistry final : public base::MemoryConsumerRegistry {
 public:
  explicit ApplicationMemoryRegistry(base::MemoryPressureSource& pressure)
      : subscription_(pressure.AddCallback(base::BindPostTaskToCurrentDefault(
            base::BindRepeating(&ApplicationMemoryRegistry::OnPressure,
                                base::Unretained(this))))) {}

  ~ApplicationMemoryRegistry() override { NotifyDestruction(); }

 private:
  using Consumers = base::ObserverList<base::MemoryConsumer>;

  void OnMemoryConsumerAdded(uint32_t,
                             std::string_view,
                             base::MemoryConsumerTraits traits,
                             base::MemoryConsumer* consumer) override {
    if (traits.affected_by_memory_pressure ==
        base::MemoryConsumerTraits::AffectedByMemoryPressure::kNo) {
      return;
    }
    auto& consumers =
        traits.release_memory_data_access ==
                base::MemoryConsumerTraits::ReleaseMemoryDataAccess::
                    kReadsAndWritesToDisk
            ? disk_writers_
            : other_consumers_;
    consumers.AddObserver(consumer);
    NotifyUpdateMemoryLimit(consumer, limit_);
  }

  void OnMemoryConsumerRemoved(uint32_t,
                               base::MemoryConsumer* consumer) override {
    disk_writers_.RemoveObserver(consumer);
    other_consumers_.RemoveObserver(consumer);
  }

  void OnPressure(base::MemoryPressureLevel pressure) {
    limit_ = GetMemoryLimit(pressure);
    UpdateConsumers(other_consumers_,
                    pressure != base::MEMORY_PRESSURE_LEVEL_NONE);
    UpdateConsumers(disk_writers_,
                    pressure == base::MEMORY_PRESSURE_LEVEL_MODERATE);
  }

  void UpdateConsumers(Consumers& consumers, bool release) {
    for (auto& consumer : consumers) {
      if (consumer.memory_limit() != limit_) {
        NotifyUpdateMemoryLimit(&consumer, limit_);
      }
    }
    if (release) {
      for (auto& consumer : consumers) {
        if (!consumer.IsPassive()) {
          NotifyReleaseMemory(&consumer);
        }
      }
    }
  }

  base::MemoryLimit limit_ = base::MemoryLimit::Default();
  Consumers other_consumers_{base::ObserverListPolicy::EXISTING_ONLY};
  Consumers disk_writers_{base::ObserverListPolicy::EXISTING_ONLY};
  base::CallbackListSubscription subscription_;
};

}

void InitializeApplicationMemoryCoordinator() {
  static base::NoDestructor<base::MemoryPressureSource> pressure;
  static base::NoDestructor<
      base::ScopedMemoryConsumerRegistry<ApplicationMemoryRegistry>>
      registry(*pressure);
  registry->Get().OnFeatureListInitialized();
  base::android::MemoryPressureListenerAndroid::Initialize(
      base::android::AttachCurrentThread());
}

}

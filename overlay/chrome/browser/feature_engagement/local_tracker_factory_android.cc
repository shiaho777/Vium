#include <memory>
#include <string>

#include "base/android/jni_string.h"
#include "base/android/scoped_java_ref.h"
#include "base/containers/flat_map.h"
#include "base/files/file_path.h"
#include "base/files/file_util.h"
#include "base/functional/bind.h"
#include "base/logging.h"
#include "base/memory/ref_counted.h"
#include "base/no_destructor.h"
#include "base/task/sequenced_task_runner.h"
#include "base/task/thread_pool.h"
#include "chrome/browser/feature_engagement/android_blue_bubble_configuration_provider.h"
#include "chrome/browser/profiles/android/vium_profile_database.h"
#include "chrome/common/chrome_constants.h"
#include "components/feature_engagement/public/pref_names.h"
#include "components/feature_engagement/public/tracker.h"
#include "components/prefs/pref_registry_simple.h"
#include "components/prefs/pref_service.h"
#include "components/prefs/pref_service_factory.h"

#include "chrome/browser/feature_engagement/jni_headers/TrackerFactoryBackend_jni.h"

namespace vium {
namespace {

std::unique_ptr<PrefService> CreatePreferences(
    const base::FilePath& directory,
    base::SequencedTaskRunner* task_runner) {
  if (!base::CreateDirectory(directory)) {
    LOG(ERROR) << "Unable to create feature engagement preferences directory";
  }
  auto registry = base::MakeRefCounted<PrefRegistrySimple>();
  feature_engagement::RegisterLocalStatePrefs(registry.get());
  PrefServiceFactory factory;
  factory.SetUserPrefsFile(directory.AppendASCII("Preferences"), task_runner);
  return factory.Create(registry);
}

class LocalTracker {
 public:
  LocalTracker(const base::FilePath& profile_directory,
               bool blue_bubble_limits_enabled) {
    auto task_runner = base::ThreadPool::CreateSequencedTaskRunner(
        {base::MayBlock(), base::TaskPriority::BEST_EFFORT,
         base::TaskShutdownBehavior::BLOCK_SHUTDOWN});
    auto tracker_directory = profile_directory.Append(
        chrome::kFeatureEngagementTrackerStorageDirname);
    auto device_directory = profile_directory.DirName().Append(
        chrome::kFeatureEngagementTrackerStorageDirname);
    prefs_ = CreatePreferences(tracker_directory, task_runner.get());
    auto providers =
        feature_engagement::Tracker::GetDefaultConfigurationProviders();
    providers.emplace_back(
        std::make_unique<
            feature_engagement::AndroidBlueBubbleConfigurationProvider>(
            base::BindRepeating([](bool enabled) { return enabled; },
                                blue_bubble_limits_enabled)));
    tracker_ = feature_engagement::Tracker::Create(
        tracker_directory, device_directory, prefs_.get(), task_runner,
        &vium::GetLocalProfileDatabase(profile_directory), nullptr, providers);
  }

  base::android::ScopedJavaLocalRef<jobject> GetJavaObject() {
    return feature_engagement::Tracker::GetJavaObject(tracker_.get());
  }

 private:
  std::unique_ptr<PrefService> prefs_;
  std::unique_ptr<feature_engagement::Tracker> tracker_;
};

}

static base::android::ScopedJavaLocalRef<jobject>
JNI_TrackerFactoryBackend_GetTrackerForLocalProfile(
    const std::string& directory,
    bool blue_bubble_limits_enabled) {
  static base::NoDestructor<
      base::flat_map<base::FilePath, std::unique_ptr<LocalTracker>>>
      trackers;
  base::FilePath profile_directory(directory);
  auto& tracker = (*trackers)[profile_directory];
  if (!tracker) {
    tracker = std::make_unique<LocalTracker>(profile_directory,
                                             blue_bubble_limits_enabled);
  }
  return tracker->GetJavaObject();
}

}

DEFINE_JNI(TrackerFactoryBackend)

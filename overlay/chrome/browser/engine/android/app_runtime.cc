#include <cstdint>
#include <string>

#include "base/android/apk_assets.h"
#include "base/android/base_jni_init.h"
#include "base/android/jni_string.h"
#include "base/android/library_loader/library_loader_hooks.h"
#include "base/android/task_scheduler/post_task_android.h"
#include "base/android/task_scheduler/task_runner_android.h"
#include "base/base_switches.h"
#include "base/check.h"
#include "base/command_line.h"
#include "base/feature_list.h"
#include "base/files/file.h"
#include "base/files/memory_mapped_file.h"
#include "base/functional/bind.h"
#include "base/i18n/icu_util.h"
#include "base/no_destructor.h"
#include "base/task/single_thread_task_executor.h"
#include "base/task/single_thread_task_runner.h"
#include "base/task/thread_pool/thread_pool_instance.h"
#include "chrome/browser/after_startup_task_utils.h"
#include "chrome/browser/engine/android/app_memory_coordinator.h"
#if defined(VIUM_WEBVIEW_APK)
#include "chrome/browser/ui/android/night_mode/vium_theme_state.h"
#endif
#include "components/strings/grit/components_strings.h"
#include "components/web_distiller/core/url_constants.h"
#include "mojo/core/embedder/embedder.h"
#include "ui/base/l10n/l10n_util.h"
#include "ui/base/resource/resource_bundle.h"
#include "ui/base/resource/resource_bundle_android.h"
#include "url/url_util.h"

#include "chrome/browser/engine/android/app_runtime_jni/ViumApplicationRuntime_jni.h"

bool NativeInitializationHook(base::android::LibraryProcessType process_type) {
  if (process_type == base::android::PROCESS_CHILD) {
    if (!base::android::OnJNIOnLoadInit()) {
      return false;
    }
    base::android::SetMainThreadFindClassHookEnabled(false);
    return true;
  }
  if (process_type != base::android::PROCESS_BROWSER ||
      !base::android::OnJNIOnLoadInit() || !base::i18n::InitializeICU()) {
    return false;
  }
  base::android::SetMainThreadFindClassHookEnabled(false);
  url::AddStandardScheme(web_distiller::kWebDistillerScheme,
                         url::SCHEME_WITH_HOST);

  const auto& command_line = *base::CommandLine::ForCurrentProcess();
  std::string disabled_features =
      command_line.GetSwitchValueASCII(switches::kDisableFeatures);
#if defined(VIUM_WEBVIEW_APK)
  if (!disabled_features.empty()) disabled_features += ',';
  disabled_features += "ApproximateGeolocationPermission";
#endif
  base::FeatureList::InitInstance(
      command_line.GetSwitchValueASCII(switches::kEnableFeatures), disabled_features);
  mojo::core::InitFeatures();
  mojo::core::Init();
  return true;
}

namespace vium {

static void JNI_ViumApplicationRuntime_InitializeApplication(
    const std::string& locale) {
  static bool initialized = false;
  if (initialized) {
    return;
  }

  static base::NoDestructor<base::SingleThreadTaskExecutor> executor(
      base::MessagePumpType::UI, true);
  base::TaskRunnerAndroid::SetUiThreadTaskRunnerCallback(base::BindRepeating(
      [](scoped_refptr<base::SingleThreadTaskRunner> ui_runner, ::TaskTraits) {
        return ui_runner;
      },
      executor->task_runner()));
  InitializeApplicationMemoryCoordinator();
  if (!base::ThreadPoolInstance::Get()) {
    base::ThreadPoolInstance::CreateAndStartWithDefaultParams("Vium");
  }
  CHECK(base::ThreadPoolInstance::Get()->WasStarted());
  ui::SetLocalePaksStoredInApk(true);
  CHECK(!ui::ResourceBundle::InitSharedInstanceWithLocale(
             locale, nullptr, ui::ResourceBundle::DO_NOT_LOAD_COMMON_RESOURCES)
             .empty());
#if defined(VIUM_WEBVIEW_APK)
  base::MemoryMappedFile::Region region;
  int fd = base::android::OpenApkAsset("assets/vium_autofill_model.pak", &region);
  CHECK_GE(fd, 0);
  ui::ResourceBundle::GetSharedInstance().AddDataPackFromFileRegion(
      base::File(fd), region, ui::kScaleFactorNone);
  night_mode::UpdateLocalThemeState();
#endif

  initialized = true;
  AfterStartupTaskUtils::BeginMonitoringStartupCompletion();
  base::PostTaskAndroid::SignalNativeSchedulerReady();
}

static std::u16string JNI_ViumApplicationRuntime_FormatSiteSettingsSummary(
    int32_t site_count) {
  return l10n_util::GetPluralStringFUTF16(IDS_DEL_SITE_SETTINGS_COUNTER,
                                         site_count);
}

static std::u16string JNI_ViumApplicationRuntime_FormatTabsSummary(
    int32_t tab_count,
    int32_t window_count) {
  if (window_count > 1) {
    return l10n_util::GetStringFUTF16(
        IDS_DEL_TABS_MULTIWINDOW_COUNTER,
        l10n_util::GetPluralStringFUTF16(IDS_TABS_COUNT, tab_count),
        l10n_util::GetPluralStringFUTF16(IDS_WINDOWS_COUNT, window_count));
  }
  return l10n_util::GetPluralStringFUTF16(IDS_DEL_TABS_COUNTER, tab_count);
}

}

DEFINE_JNI(ViumApplicationRuntime)

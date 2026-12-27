#include "chrome/browser/ui/android/night_mode/vium_theme_state.h"

#include <optional>

#include "base/android/jni_android.h"
#include "base/command_line.h"
#include "chrome/browser/ui/android/night_mode/jni_headers/GlobalNightModeStateController_jni.h"
#include "chrome/browser/ui/android/night_mode/jni_headers/NightModeUtils_jni.h"
#include "ui/base/ui_base_switches.h"
#include "ui/native_theme/native_theme.h"

namespace night_mode {

void UpdateLocalThemeState() {
  using Scheme = ui::NativeTheme::PreferredColorScheme;
  const int setting =
      NightModeUtilsJni::getThemeSetting(base::android::AttachCurrentThread());
  std::optional<Scheme> scheme;
  if (setting == 1) {
    scheme = Scheme::kLight;
  } else if (setting == 2 || base::CommandLine::ForCurrentProcess()->HasSwitch(
                                 switches::kForceDarkMode)) {
    scheme = Scheme::kDark;
  }
  ui::NativeTheme::SetPreferredColorSchemeOverride(scheme);
}

static void JNI_GlobalNightModeStateController_OnThemeSettingChanged() {
  UpdateLocalThemeState();
}

}  // namespace night_mode

DEFINE_JNI(GlobalNightModeStateController)

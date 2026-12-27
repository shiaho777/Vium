#include "ui/android/modal_dialog_wrapper.h"

#include <utility>

#include "ui/android/window_android.h"
#include "ui/base/models/dialog_model.h"
#include "ui/display/screen.h"

namespace ui {
namespace {

float GetScaleFactor(WindowAndroid* window) {
  auto* screen = display::Screen::Get();
  return screen ? screen->GetPreferredScaleFactorForWindow(window).value_or(1.0f)
                : 1.0f;
}

}

void ModalDialogWrapper::ShowTabModal(std::unique_ptr<DialogModel> dialog_model,
                                     WindowAndroid* window) {
  if (window) {
    ShowTabModal(std::move(dialog_model), window->GetJavaObject(),
                 GetScaleFactor(window));
  }
}

}

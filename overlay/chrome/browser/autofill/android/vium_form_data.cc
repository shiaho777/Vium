#include <stdint.h>

#include <limits>
#include <string>
#include <utility>

#include "base/android/callback_android.h"
#include "base/android/jni_string.h"
#include "base/files/file_path.h"
#include "base/time/time.h"
#include "chrome/browser/autofill/android/vium_personal_data_service.h"

#include "chrome/browser/autofill/android/local_form_data_jni/ViumFormDataProvider_jni.h"

namespace vium {
namespace {

base::Time FromJavaMillis(int64_t milliseconds) {
  if (milliseconds == std::numeric_limits<int64_t>::min()) {
    return base::Time::Min();
  }
  if (milliseconds == std::numeric_limits<int64_t>::max()) {
    return base::Time::Max();
  }
  return base::Time::FromMillisecondsSinceUnixEpoch(milliseconds);
}

}

static void JNI_ViumFormDataProvider_GetFormDataSummary(
    JNIEnv* env,
    const std::string& profile_directory,
    const jni_zero::JavaRef<jobject>& image_fetcher,
    int64_t begin_millis,
    int64_t end_millis,
    base::OnceCallback<void(std::u16string)> on_complete) {
  GetLocalPersonalDataSummary(
      base::FilePath(profile_directory), image_fetcher,
      FromJavaMillis(begin_millis), FromJavaMillis(end_millis),
      std::move(on_complete));
}

static void JNI_ViumFormDataProvider_ClearFormData(
    JNIEnv* env,
    const std::string& profile_directory,
    const jni_zero::JavaRef<jobject>& image_fetcher,
    int64_t begin_millis,
    int64_t end_millis,
    base::OnceCallback<void(bool)> on_complete) {
  ClearLocalPersonalData(base::FilePath(profile_directory), image_fetcher,
                         FromJavaMillis(begin_millis),
                         FromJavaMillis(end_millis), std::move(on_complete));
}

}

DEFINE_JNI(ViumFormDataProvider)

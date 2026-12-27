#include "chrome/browser/android/favicon_helper.h"

#include "base/android/jni_android.h"
#include "base/android/jni_string.h"
#include "base/files/file_path.h"
#include "chrome/browser/history/android/vium_profile_history.h"

#include "chrome/browser/ui/android/favicon/profile_jni_headers/FaviconProfile_jni.h"

FaviconHelper::ProfileServices FaviconHelper::GetProfileServices(
    const base::android::JavaRef<jobject>& java_profile,
    bool) {
  if (!java_profile) {
    return {};
  }
  JNIEnv* env = base::android::AttachCurrentThread();
  auto directory = Java_FaviconProfile_getDirectory(env, java_profile);
  if (!directory) {
    return {};
  }

  return {
      .favicon_service = vium::GetLocalFaviconService(base::FilePath(
          base::android::ConvertJavaStringToUTF8(env, directory))),
      .off_the_record = Java_FaviconProfile_isOffTheRecord(env, java_profile),
  };
}

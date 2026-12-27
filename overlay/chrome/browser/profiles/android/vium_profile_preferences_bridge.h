#ifndef CHROME_BROWSER_PROFILES_ANDROID_VIUM_PROFILE_PREFERENCES_BRIDGE_H_
#define CHROME_BROWSER_PROFILES_ANDROID_VIUM_PROFILE_PREFERENCES_BRIDGE_H_

#include "base/android/scoped_java_ref.h"
#include "base/files/file_path.h"

class PrefService;

namespace vium {

base::FilePath GetLocalProfileDirectory(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& profile);

PrefService& GetLocalLanguagePreferences(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& profile);

}

#endif

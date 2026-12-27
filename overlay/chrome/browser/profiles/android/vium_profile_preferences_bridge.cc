#include "chrome/browser/profiles/android/vium_profile_preferences_bridge.h"

#include <cstdint>
#include <string>

#include "base/android/jni_string.h"
#include "base/files/file_path.h"
#include "base/values.h"
#include "chrome/browser/prefs/session_startup_pref.h"
#include "chrome/browser/profiles/android/vium_profile_preferences.h"
#include "chrome/common/startup_pref_names.h"
#include "components/prefs/pref_service.h"

#include "chrome/android/local_profile_preferences_jni/ProfilePreferences_jni.h"

namespace vium {

base::FilePath GetLocalProfileDirectory(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& profile) {
  return base::FilePath(Java_ProfilePreferences_getProfilePath(env, profile));
}

PrefService& GetLocalLanguagePreferences(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& profile) {
  return GetLocalProfilePreferences(
      base::FilePath(Java_ProfilePreferences_getLanguageProfilePath(env, profile)));
}

static base::android::ScopedJavaLocalRef<jobject>
JNI_ProfilePreferences_GetPreferences(JNIEnv* env,
                                     const std::string& profile_path) {
  return GetLocalProfilePreferences(base::FilePath(profile_path)).GetJavaObject();
}

static base::android::ScopedJavaLocalRef<jobject>
JNI_ProfilePreferences_GetStartupPreferences(
    JNIEnv* env,
    const std::string& profile_path,
    bool restore_by_default) {
  auto& preferences = GetLocalProfilePreferences(base::FilePath(profile_path));
  preferences.SetDefaultPrefValue(
      prefs::kRestoreOnStartup,
      base::Value(restore_by_default ? SessionStartupPref::kPrefValueLast
                                    : SessionStartupPref::kPrefValueNewTab));
  return preferences.GetJavaObject();
}

static int64_t JNI_ProfilePreferences_GetReaderPreferencesPointer(
    const std::string& profile_path) {
  return reinterpret_cast<intptr_t>(
      &GetLocalDistilledPagePreferences(base::FilePath(profile_path)));
}

}

DEFINE_JNI(ProfilePreferences)

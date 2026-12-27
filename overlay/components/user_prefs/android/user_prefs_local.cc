#include "base/android/scoped_java_ref.h"
#include "components/user_prefs/android/jni_headers/UserPrefs_jni.h"

namespace user_prefs {

static jni_zero::ScopedJavaLocalRef<jobject> JNI_UserPrefs_Get(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& context) {
  return Java_UserPrefs_getProviderPrefs(env, context);
}

static bool JNI_UserPrefs_AreNativePrefsLoaded(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& context) {
  return Java_UserPrefs_areProviderPrefsLoaded(env, context);
}

}  // namespace user_prefs

DEFINE_JNI(UserPrefs)

#include <stdint.h>

#include <string>
#include <vector>

#include "base/android/jni_string.h"
#include "base/android/scoped_java_ref.h"
#include "chrome/browser/safety_hub/android/jni_headers/PermissionsData_jni.h"
#include "chrome/browser/safety_hub/android/jni_headers/UnusedSitePermissionsBridge_jni.h"
#include "chrome/browser/ui/safety_hub/unused_permissions_policy.h"
#include "components/page_info/permission_labels.h"

static jni_zero::ScopedJavaLocalRef<jobjectArray>
JNI_UnusedSitePermissionsBridge_GetRevokedPermissions(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& profile) {
  return Java_UnusedSitePermissionsBridge_getLocalRevokedPermissions(env,
                                                                     profile);
}

static void JNI_UnusedSitePermissionsBridge_RegrantPermissions(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& profile,
    const std::string& origin) {
  Java_UnusedSitePermissionsBridge_regrantLocalPermissions(env, profile,
                                                           origin);
}

static void JNI_UnusedSitePermissionsBridge_UndoRegrantPermissions(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& profile,
    const jni_zero::JavaRef<jobject>& permissions) {
  Java_UnusedSitePermissionsBridge_undoRegrantLocalPermissions(env, profile,
                                                               permissions);
}

static void JNI_UnusedSitePermissionsBridge_ClearRevokedPermissionsReviewList(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& profile) {
  Java_UnusedSitePermissionsBridge_clearLocalRevokedPermissions(env, profile);
}

static void JNI_UnusedSitePermissionsBridge_RestoreRevokedPermissionsReviewList(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& profile,
    const jni_zero::JavaRef<jobjectArray>& permissions) {
  Java_UnusedSitePermissionsBridge_restoreLocalRevokedPermissions(env, profile,
                                                                  permissions);
}

static std::vector<std::u16string>
JNI_UnusedSitePermissionsBridge_ContentSettingsTypeToString(
    const std::vector<int32_t>& types) {
  std::vector<std::u16string> labels;
  labels.reserve(types.size());
  for (int32_t type : types) {
    labels.push_back(page_info::PermissionTypeToUIString(
        static_cast<ContentSettingsType>(type)));
  }
  return labels;
}

static std::vector<int64_t>
JNI_UnusedSitePermissionsBridge_GetLocalRevocationPolicy(
    const std::vector<int32_t>& types) {
  return safety_hub::GetUnusedPermissionRevocationPolicy(types);
}

DEFINE_JNI(PermissionsData)
DEFINE_JNI(UnusedSitePermissionsBridge)

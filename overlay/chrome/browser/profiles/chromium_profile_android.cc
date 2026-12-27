#include "base/android/scoped_java_ref.h"
#include "chrome/browser/profiles/profile.h"
#include "content/public/browser/web_contents.h"

#include "chrome/browser/profiles/android/jni_headers/ChromiumProfile_jni.h"

static jni_zero::ScopedJavaLocalRef<jobject> JNI_ChromiumProfile_FromWebContents(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& java_web_contents) {
  auto* web_contents =
      content::WebContents::FromJavaWebContents(java_web_contents);
  if (!web_contents) {
    return nullptr;
  }
  Profile* profile =
      Profile::FromBrowserContext(web_contents->GetBrowserContext());
  if (!profile) {
    return nullptr;
  }
  return profile->GetJavaObject();
}

DEFINE_JNI(ChromiumProfile)

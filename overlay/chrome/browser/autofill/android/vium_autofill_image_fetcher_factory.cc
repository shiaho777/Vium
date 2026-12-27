#include "base/android/scoped_java_ref.h"

#include "chrome/browser/autofill/android/autofill_image_fetcher_jni/AutofillImageFetcherFactory_jni.h"

namespace autofill {

static jni_zero::ScopedJavaLocalRef<jobject>
JNI_AutofillImageFetcherFactory_GetForProfile(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& jprofile) {
  return Java_AutofillImageFetcherFactory_getForLocalProfile(env, jprofile);
}

}

DEFINE_JNI(AutofillImageFetcherFactory)

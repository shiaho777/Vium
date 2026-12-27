#include <cstdint>
#include <string>

#include "base/android/jni_string.h"
#include "chrome/browser/download/download_fail_state_message.h"
#include "components/download/public/common/resume_mode.h"
#include "url/gurl.h"

#include "chrome/browser/download/android/resume_policy_jni/DownloadResumePolicy_jni.h"

static int32_t JNI_DownloadResumePolicy_GetResumeMode(
    const std::string& url,
    offline_items_collection::FailState fail_state) {
  return static_cast<int32_t>(download::GetDownloadResumeMode(
      GURL(url), download::GetInterruptReason(fail_state), false, true));
}

DEFINE_JNI(DownloadResumePolicy)

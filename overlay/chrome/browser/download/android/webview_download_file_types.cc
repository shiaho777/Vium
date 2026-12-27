#include <string>

#include "base/android/jni_string.h"
#include "base/files/file_path.h"
#include "base/no_destructor.h"
#include "components/safe_browsing/content/common/file_type_policies/file_type_policies.h"
#include "net/base/filename_util.h"
#include "url/gurl.h"

#include "chrome/browser/download/android/webview_download_file_types_jni/WebViewDownloadFileTypes_jni.h"

namespace vium {
namespace {

class LocalFileTypePolicies : public safe_browsing::FileTypePolicies {
 public:
  LocalFileTypePolicies() { PopulateFromDynamicUpdate(ReadResourceBundle()); }

  bool IsLoaded() const { return loaded_; }

 protected:
  UpdateResult PopulateFromBinaryPb(const std::string& binary_pb) override {
    auto result = FileTypePolicies::PopulateFromBinaryPb(binary_pb);
    loaded_ = result == UpdateResult::SUCCESS;
    return result;
  }

 private:
  bool loaded_ = false;
};

}

static std::u16string JNI_WebViewDownloadFileTypes_GenerateFileName(
    const std::string& url,
    const std::string& disposition,
    const std::string& mime) {
  return net::GetSuggestedFilename(GURL(url), disposition, "", "", mime, "download");
}

static bool JNI_WebViewDownloadFileTypes_RequiresWarning(
    const std::string& filename,
    bool user_gesture) {
  static base::NoDestructor<LocalFileTypePolicies> policies;
  if (!policies->IsLoaded()) {
    return true;
  }
  auto level =
      policies->GetFileDangerLevel(base::FilePath(filename), GURL(), nullptr);
  return level == safe_browsing::DownloadFileType::DANGEROUS ||
         (level == safe_browsing::DownloadFileType::ALLOW_ON_USER_GESTURE &&
          !user_gesture);
}

}

DEFINE_JNI(WebViewDownloadFileTypes)

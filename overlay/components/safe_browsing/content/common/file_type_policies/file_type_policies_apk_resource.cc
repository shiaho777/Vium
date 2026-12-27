#include "components/safe_browsing/content/common/file_type_policies/file_type_policies.h"

#include "base/android/apk_assets.h"
#include "base/files/file.h"
#include "base/files/memory_mapped_file.h"

namespace safe_browsing {

std::string FileTypePolicies::ReadResourceBundle() {
  base::MemoryMappedFile::Region region;
  int fd = base::android::OpenApkAsset("assets/download_file_types.pb", &region);
  base::MemoryMappedFile file;
  if (fd < 0 || !file.Initialize(base::File(fd), region)) {
    return {};
  }
  return std::string(reinterpret_cast<const char*>(file.data()), file.length());
}

}

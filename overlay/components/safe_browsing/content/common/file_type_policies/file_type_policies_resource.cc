#include "components/safe_browsing/content/common/file_type_policies/file_type_policies.h"

#include "components/grit/components_resources.h"
#include "ui/base/resource/resource_bundle.h"

namespace safe_browsing {

std::string FileTypePolicies::ReadResourceBundle() {
  ui::ResourceBundle& bundle = ui::ResourceBundle::GetSharedInstance();
  return bundle.LoadDataResourceString(IDR_DOWNLOAD_FILE_TYPES_PB);
}

}

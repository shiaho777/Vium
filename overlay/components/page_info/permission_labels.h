#ifndef COMPONENTS_PAGE_INFO_PERMISSION_LABELS_H_
#define COMPONENTS_PAGE_INFO_PERMISSION_LABELS_H_

#include <string>

#include "base/containers/span.h"
#include "components/content_settings/core/common/content_settings_types.h"

namespace page_info {

struct PermissionUIInfo {
  ContentSettingsType type;
  int string_id;
  int string_id_mid_sentence;
};

base::span<const PermissionUIInfo> GetContentSettingsUIInfo();
std::u16string PermissionTypeToUIString(ContentSettingsType type);

}  // namespace page_info

#endif

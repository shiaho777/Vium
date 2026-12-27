#ifndef CHROME_BROWSER_UI_SAFETY_HUB_UNUSED_PERMISSIONS_POLICY_H_
#define CHROME_BROWSER_UI_SAFETY_HUB_UNUSED_PERMISSIONS_POLICY_H_

#include <stdint.h>

#include <vector>

#include "base/time/time.h"

namespace safety_hub {

base::TimeDelta GetUnusedPermissionRevocationThreshold();
std::vector<int64_t> GetUnusedPermissionRevocationPolicy(
    const std::vector<int32_t>& types);

}  // namespace safety_hub

#endif

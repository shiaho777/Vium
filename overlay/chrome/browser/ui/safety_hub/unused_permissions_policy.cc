#include "chrome/browser/ui/safety_hub/unused_permissions_policy.h"

#include "components/content_settings/core/browser/content_settings_utils.h"
#include "components/content_settings/core/browser/permission_settings_registry.h"
#include "components/content_settings/core/common/content_settings.h"
#include "components/content_settings/core/common/features.h"
#include "components/safety_check/safety_check.h"

namespace safety_hub {
namespace {

constexpr base::TimeDelta kRevocationThresholdNoDelayForTesting = base::Days(0);
constexpr base::TimeDelta kRevocationThresholdWithDelayForTesting =
    base::Minutes(5);

// Determines the time interval after which sites are considered to be unused
// and their permissions will be revoked.
const base::TimeDelta kUnusedSitePermissionsRevocationThreshold =
    base::Days(60);

}  // namespace

base::TimeDelta GetUnusedPermissionRevocationThreshold() {
  // TODO(crbug.com/40250875): Clean up no delay revocation after the feature is
  // ready. Today, no delay revocation is necessary to enable manual testing.
  if (content_settings::features::kSafetyCheckUnusedSitePermissionsNoDelay
          .Get()) {
    return kRevocationThresholdNoDelayForTesting;
  } else if (content_settings::features::
                 kSafetyCheckUnusedSitePermissionsWithDelay.Get()) {
    return kRevocationThresholdWithDelayForTesting;
  }
  return kUnusedSitePermissionsRevocationThreshold;
}

std::vector<int64_t> GetUnusedPermissionRevocationPolicy(
    const std::vector<int32_t>& types) {
  std::vector<int64_t> policy = {
      GetUnusedPermissionRevocationThreshold().InMilliseconds(),
      safety_check::GetUnusedSitePermissionsRevocationCleanUpThreshold()
          .InMilliseconds(),
      content_settings::GetCoarseVisitedTimePrecision().InMilliseconds(),
  };
  auto* registry = content_settings::PermissionSettingsRegistry::GetInstance();
  for (int32_t value : types) {
    auto type = static_cast<ContentSettingsType>(value);
    const auto* info = registry->Get(type);
    policy.push_back(
        info &&
        content_settings::CanBeAutoRevokedAsUnusedPermission(
            type, info->delegate().ToPermissionSetting(CONTENT_SETTING_ALLOW)));
  }
  return policy;
}

}  // namespace safety_hub

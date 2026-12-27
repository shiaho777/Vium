#ifndef COMPONENTS_OPTIMIZATION_GUIDE_CORE_FEATURE_REGISTRY_ENTERPRISE_POLICY_VALUE_H_
#define COMPONENTS_OPTIMIZATION_GUIDE_CORE_FEATURE_REGISTRY_ENTERPRISE_POLICY_VALUE_H_

namespace optimization_guide {

// The possible values for the model execution enterprise policy.
// LINT.IfChange(EnterprisePolicyValue)
enum class EnterprisePolicyValue {
  kAllow = 0,
  kAllowWithoutLogging = 1,
  kDisable = 2,
};
// LINT.ThenChange(//chrome/browser/resources/settings/ai_page/constants.ts:ModelExecutionEnterprisePolicyValue)

}

#endif

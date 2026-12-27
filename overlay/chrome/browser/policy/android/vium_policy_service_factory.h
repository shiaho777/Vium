#ifndef CHROME_BROWSER_POLICY_ANDROID_VIUM_POLICY_SERVICE_FACTORY_H_
#define CHROME_BROWSER_POLICY_ANDROID_VIUM_POLICY_SERVICE_FACTORY_H_

namespace policy {
class PolicyService;
}

namespace vium {
policy::PolicyService& GetLocalPolicyService();
}

#endif

#include "chrome/browser/policy/android/vium_policy_service_factory.h"

#include <cstdint>
#include <memory>
#include <string>

#include "base/android/jni_string.h"
#include "base/android/scoped_java_ref.h"
#include "base/no_destructor.h"
#include "base/values.h"
#include "chrome/browser/policy/android/local_policy_jni/PolicyServiceFactory_jni.h"
#include "components/policy/core/browser/policy_error_map.h"
#include "components/policy/core/browser/url_list/incognito_mode_policy_handler.h"
#include "components/policy/core/browser/url_list/url_list_policy_pref_names.h"
#include "components/policy/core/common/android/android_combined_policy_provider.h"
#include "components/policy/core/common/android/policy_service_android.h"
#include "components/policy/core/common/chrome_schema.h"
#include "components/policy/core/common/configuration_policy_provider.h"
#include "components/policy/core/common/policy_bundle.h"
#include "components/policy/core/common/policy_map.h"
#include "components/policy/core/common/policy_namespace.h"
#include "components/policy/core/common/policy_pref_names.h"
#include "components/policy/core/common/policy_service_impl.h"
#include "components/policy/core/common/policy_types.h"
#include "components/policy/core/common/schema_registry.h"
#include "components/policy/policy_constants.h"
#include "components/prefs/pref_value_map.h"
#include "components/strings/grit/components_strings.h"
#include "ui/base/l10n/l10n_util.h"

namespace vium {

namespace {

class ApplicationPolicyService
    : public policy::ConfigurationPolicyProvider::Observer {
 public:
  ApplicationPolicyService() {
    registry_.RegisterComponent(
        policy::PolicyNamespace(policy::POLICY_DOMAIN_CHROME, ""),
        policy::GetChromeSchema());
    registry_.SetAllDomainsReady();

    provider_ =
        std::make_unique<policy::android::AndroidCombinedPolicyProvider>(
            &registry_);
    provider_->Init(&registry_);
    provider_->AddObserver(this);
    OnUpdatePolicy(provider_.get());
    service_ = std::make_unique<policy::PolicyServiceImpl>(
        policy::PolicyServiceImpl::Providers{provider_.get()},
        policy::PolicyServiceImpl::ScopeForMetrics::kMachine);
  }

  base::android::ScopedJavaLocalRef<jobject> GetJavaService() {
    return service_->GetPolicyServiceAndroid()->GetJavaObject();
  }

  policy::PolicyService& GetService() { return *service_; }

  bool IsBrowserManaged() const {
    return !provider_->policies()
                .Get(policy::PolicyNamespace(policy::POLICY_DOMAIN_CHROME, ""))
                .empty();
  }

  int32_t GetIncognitoRestrictions() const { return incognito_restrictions_; }

  int32_t GetNetworkPredictionPolicy(bool recommended) const {
    const auto& policies = service_->GetPolicies(
        policy::PolicyNamespace(policy::POLICY_DOMAIN_CHROME, ""));
    const auto* entry = policies.Get(policy::key::kNetworkPredictionOptions);
    const auto level = recommended ? policy::POLICY_LEVEL_RECOMMENDED
                                   : policy::POLICY_LEVEL_MANDATORY;
    if (!entry || entry->level != level) {
      return -1;
    }
    const auto* value = entry->value(base::Value::Type::INTEGER);
    if (!value) {
      return -1;
    }
    int option = value->GetInt();
    return option >= 0 && option <= 2 ? option : 2;
  }

  void OnUpdatePolicy(policy::ConfigurationPolicyProvider* provider) override {
    incognito_restrictions_ =
        CalculateIncognitoRestrictions(provider->policies().Get(
            policy::PolicyNamespace(policy::POLICY_DOMAIN_CHROME, "")));
  }

 private:
  static int32_t CalculateIncognitoRestrictions(
      const policy::PolicyMap& policies) {
    policy::IncognitoModePolicyHandler handler;
    policy::PolicyErrorMap errors;
    PrefValueMap prefs;
    if (handler.CheckPolicySettings(policies, &errors)) {
      handler.ApplyPolicySettings(policies, &prefs);
    }

    int availability =
        static_cast<int>(policy::IncognitoModeAvailability::kEnabled);
    const bool has_availability = prefs.GetInteger(
        policy::policy_prefs::kIncognitoModeAvailability, &availability);
    const bool has_url_rules =
        prefs.GetValue(policy::policy_prefs::kIncognitoModeUrlAllowlist,
                       nullptr) ||
        prefs.GetValue(policy::policy_prefs::kIncognitoModeUrlBlocklist,
                       nullptr);

    constexpr int32_t kDisabled = 1 << 0;
    constexpr int32_t kForced = 1 << 1;
    constexpr int32_t kManaged = 1 << 2;
    constexpr int32_t kHasUrlRules = 1 << 3;
    int32_t restrictions = 0;
    if (availability ==
        static_cast<int>(policy::IncognitoModeAvailability::kDisabled)) {
      restrictions |= kDisabled;
    } else if (availability ==
               static_cast<int>(policy::IncognitoModeAvailability::kForced)) {
      restrictions |= kForced;
    }
    if (has_availability || has_url_rules) {
      restrictions |= kManaged;
    }
    if (has_url_rules) {
      restrictions |= kHasUrlRules;
    }
    return restrictions;
  }

  policy::SchemaRegistry registry_;
  std::unique_ptr<policy::android::AndroidCombinedPolicyProvider> provider_;
  std::unique_ptr<policy::PolicyServiceImpl> service_;
  int32_t incognito_restrictions_ = 0;
};

ApplicationPolicyService& GetApplicationPolicyService() {
  static base::NoDestructor<ApplicationPolicyService> service;
  return *service;
}

}  // namespace

policy::PolicyService& GetLocalPolicyService() {
  return GetApplicationPolicyService().GetService();
}

static base::android::ScopedJavaLocalRef<jobject>
JNI_PolicyServiceFactory_GetApplicationPolicyService() {
  return GetApplicationPolicyService().GetJavaService();
}

static bool JNI_PolicyServiceFactory_IsBrowserManaged() {
  return GetApplicationPolicyService().IsBrowserManaged();
}

static std::u16string JNI_PolicyServiceFactory_GetBrowserManagementTitle() {
  return l10n_util::GetStringUTF16(
      GetApplicationPolicyService().IsBrowserManaged()
          ? IDS_MANAGEMENT_SUBTITLE
          : IDS_MANAGEMENT_NOT_MANAGED_SUBTITLE);
}

static int32_t JNI_PolicyServiceFactory_GetIncognitoRestrictions() {
  return GetApplicationPolicyService().GetIncognitoRestrictions();
}

static int32_t JNI_PolicyServiceFactory_GetNetworkPredictionPolicy(
    bool recommended) {
  return GetApplicationPolicyService().GetNetworkPredictionPolicy(recommended);
}

}  // namespace vium

DEFINE_JNI(PolicyServiceFactory)

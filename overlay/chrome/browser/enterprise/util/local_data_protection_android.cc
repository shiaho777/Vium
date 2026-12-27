#include <map>
#include <memory>
#include <string>
#include <utility>

#include "base/android/jni_string.h"
#include "base/files/file_path.h"
#include "base/no_destructor.h"
#include "base/values.h"
#include "chrome/browser/policy/android/vium_policy_service_factory.h"
#include "chrome/browser/profiles/android/vium_profile_preferences.h"
#include "components/enterprise/data_controls/core/browser/rules_service_base.h"
#include "components/policy/core/common/policy_map.h"
#include "components/policy/core/common/policy_namespace.h"
#include "components/policy/core/common/policy_service.h"
#include "components/policy/policy_constants.h"
#include "url/gurl.h"

#include "chrome/browser/enterprise/util/local_data_protection_jni/WebViewDataProtectionPolicy_jni.h"

namespace vium {
namespace {

class LocalRulesService final : public data_controls::RulesServiceBase {
 public:
  LocalRulesService(PrefService& prefs, bool incognito)
      : RulesServiceBase(&prefs), incognito_(incognito) {}

 private:
  bool incognito_profile() const override { return incognito_; }

  const bool incognito_;
};

const LocalRulesService& GetRules(const base::FilePath& directory,
                                 bool incognito) {
  using Key = std::pair<base::FilePath, bool>;
  static base::NoDestructor<std::map<Key, std::unique_ptr<LocalRulesService>>>
      services;
  auto [it, inserted] = services->try_emplace(Key(directory, incognito));
  if (inserted) {
    it->second = std::make_unique<LocalRulesService>(
        GetLocalProfilePreferences(directory), incognito);
  }
  return *it->second;
}

const policy::PolicyMap& GetPolicies() {
  return GetLocalPolicyService().GetPolicies(
      policy::PolicyNamespace(policy::POLICY_DOMAIN_CHROME, ""));
}

}

static bool JNI_WebViewDataProtectionPolicy_HasBlockingScreenshotRule(
    const std::string& directory) {
  return GetRules(base::FilePath(directory), false).HasBlockingScreenshotRule();
}

static bool JNI_WebViewDataProtectionPolicy_BlockScreenshots(
    const std::string& directory,
    const std::string& url,
    bool incognito) {
  return GetRules(base::FilePath(directory), incognito).BlockScreenshots(GURL(url));
}

static bool JNI_WebViewDataProtectionPolicy_HasRealtimeUrlCheckPolicy() {
  const auto* value = GetPolicies().GetValue(
      policy::key::kEnterpriseRealTimeUrlCheckMode, base::Value::Type::INTEGER);
  return value && value->GetInt() > 0;
}

static bool JNI_WebViewDataProtectionPolicy_HasDataControlsRules() {
  const auto* value = GetPolicies().GetValue(policy::key::kDataControlsRules,
                                             base::Value::Type::LIST);
  return value && !value->GetList().empty();
}

}

DEFINE_JNI(WebViewDataProtectionPolicy)

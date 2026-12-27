#include "chrome/browser/search_engines/android/vium_profile_search_services.h"

#include <map>
#include <memory>
#include <string>
#include <utility>

#include "base/android/jni_android.h"
#include "base/android/jni_string.h"
#include "base/check.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/memory/scoped_refptr.h"
#include "base/no_destructor.h"
#include "base/sequence_checker.h"
#include "chrome/browser/profiles/android/vium_profile_crypto.h"
#include "chrome/browser/regional_capabilities/regional_capabilities_service_client_android.h"
#include "components/country_codes/country_codes.h"
#include "components/metrics/metrics_pref_names.h"
#include "components/metrics/profile_metrics_service.h"
#include "components/os_crypt/async/common/encryptor.h"
#include "components/policy/core/common/management/platform_management_service.h"
#include "components/prefs/in_memory_pref_store.h"
#include "components/prefs/pref_registry_simple.h"
#include "components/prefs/pref_service.h"
#include "components/prefs/pref_service_factory.h"
#include "components/prefs/pref_store.h"
#include "components/regional_capabilities/regional_capabilities_service.h"
#include "components/search_engines/profile_search_service.h"
#include "components/search_engines/search_engine_choice/search_engine_choice_service.h"
#include "components/search_engines/search_terms_data.h"
#include "components/search_engines/template_url.h"
#include "components/search_engines/template_url_service.h"
#include "url/gurl.h"

#include "chrome/browser/search_engines/android/local_profile_search_jni/ViumProfileSearchServices_jni.h"

namespace vium {
namespace {

using search_engines::ProfileSearchService;
using search_engines::SearchEngineChoiceService;

class DeviceSearchTermsData final : public SearchTermsData {
 public:
  std::string GetApplicationLocale() const override {
    return Java_ViumProfileSearchServices_getApplicationLocale(
        base::android::AttachCurrentThread());
  }
};

class LocalSearchEngineChoiceClient final
    : public SearchEngineChoiceService::Client {
 public:
  country_codes::CountryId GetVariationsCountry() override { return {}; }
  bool IsProfileEligibleForDseGuestPropagation() override { return false; }
  bool IsDeviceRestoreDetectedInCurrentSession() override { return false; }
  bool DoesChoicePredateDeviceRestore(
      const search_engines::ChoiceCompletionMetadata&) override {
    return false;
  }
};

std::unique_ptr<PrefService> CreateLocalState() {
  auto registry = base::MakeRefCounted<PrefRegistrySimple>();
  SearchEngineChoiceService::RegisterLocalStatePrefs(registry.get());
  registry->RegisterBooleanPref(metrics::prefs::kMetricsReportingEnabled,
                                false);
  PrefServiceFactory factory;
  factory.set_user_prefs(base::MakeRefCounted<InMemoryPrefStore>());
  return factory.Create(registry);
}

class LocalSearchState {
 public:
  LocalSearchState() {
    GetLocalProfileEncryptor(base::BindOnce(
        [](LocalSearchState* state,
           scoped_refptr<os_crypt_async::Encryptor> encryptor) {
          state->encryptor_ = std::move(encryptor);
        },
        base::Unretained(this)));
    CHECK(encryptor_);
  }

  ProfileSearchService& GetForProfile(const base::FilePath& directory) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    CHECK(directory.IsAbsolute() && !directory.ReferencesParent());
    auto [entry, inserted] = profiles_.try_emplace(directory);
    if (inserted) {
      ProfileSearchService::Clients clients;
      clients.regional = std::make_unique<
          regional_capabilities::RegionalCapabilitiesServiceClientAndroid>();
      clients.choice = std::make_unique<LocalSearchEngineChoiceClient>();
      clients.search_terms = std::make_unique<DeviceSearchTermsData>();
      entry->second.service = std::make_unique<ProfileSearchService>(
          directory,
          ProfileSearchService::CreatePreferences(
              directory, nullptr,
              ProfileSearchService::PreferenceReadMode::kSynchronous),
          encryptor_, *local_state_, nullptr,
          *policy::PlatformManagementService::GetInstance(),
          entry->second.metrics_service, std::move(clients));
    }
    return *entry->second.service;
  }

 private:
  struct ProfileEntry {
    metrics::ProfileMetricsService metrics_service;
    std::unique_ptr<ProfileSearchService> service;
  };

  SEQUENCE_CHECKER(sequence_checker_);
  std::unique_ptr<PrefService> local_state_ = CreateLocalState();
  scoped_refptr<os_crypt_async::Encryptor> encryptor_;
  std::map<base::FilePath, ProfileEntry> profiles_;
};

ProfileSearchService& GetForProfile(const base::FilePath& directory) {
  static base::NoDestructor<LocalSearchState> state;
  return state->GetForProfile(directory);
}

}

TemplateURLService& GetLocalTemplateUrlService(
    const base::FilePath& directory) {
  return GetForProfile(directory).template_url_service();
}

static std::string JNI_ViumProfileSearchServices_GetPreconnectOrigin(
    const std::string& profile_directory) {
  auto& service =
      GetLocalTemplateUrlService(base::FilePath(profile_directory));
  const auto* engine = service.GetDefaultSearchProvider();
  if (!engine || !engine->data().preconnect_to_search_url) {
    return {};
  }
  GURL url = engine->GenerateSearchURL(service.search_terms_data());
  if (!url.is_valid() || !url.SchemeIsHTTPOrHTTPS() || !url.has_host()) {
    return {};
  }
  return url.DeprecatedGetOriginAsURL().spec();
}

static jni_zero::ScopedJavaLocalRef<jobject>
JNI_ViumProfileSearchServices_GetTemplateUrlService(
    const std::string& profile_directory) {
  return GetLocalTemplateUrlService(base::FilePath(profile_directory))
      .GetJavaObject();
}

static jni_zero::ScopedJavaLocalRef<jobject>
JNI_ViumProfileSearchServices_GetRegionalCapabilitiesService(
    const std::string& profile_directory) {
  return GetForProfile(base::FilePath(profile_directory))
      .regional_capabilities_service()
      .GetJavaObject();
}

}

DEFINE_JNI(ViumProfileSearchServices)

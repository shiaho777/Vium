#ifndef COMPONENTS_SEARCH_ENGINES_PROFILE_SEARCH_SERVICE_H_
#define COMPONENTS_SEARCH_ENGINES_PROFILE_SEARCH_SERVICE_H_

#include <memory>

#include "base/memory/scoped_refptr.h"
#include "base/sequence_checker.h"
#include "components/regional_capabilities/regional_capabilities_service.h"
#include "components/search_engines/search_engine_choice/search_engine_choice_service.h"

class KeywordWebDataService;
class PrefService;
class PrefStore;
class SearchTermsData;
class TemplateURLService;
class TemplateURLServiceClient;
class WebDatabaseService;

namespace base {
class FilePath;
}

namespace os_crypt_async {
class Encryptor;
}

namespace search_engines {

class ProfileSearchService {
 public:
  enum class PreferenceReadMode { kAsync, kSynchronous };

  struct Clients {
    Clients();
    Clients(Clients&&);
    ~Clients();

    std::unique_ptr<regional_capabilities::RegionalCapabilitiesService::Client>
        regional;
    std::unique_ptr<SearchEngineChoiceService::Client> choice;
    std::unique_ptr<SearchTermsData> search_terms;
    std::unique_ptr<TemplateURLServiceClient> history;
  };

  static std::unique_ptr<PrefService> CreatePreferences(
      const base::FilePath& profile_directory,
      scoped_refptr<PrefStore> managed_preferences,
      PreferenceReadMode mode = PreferenceReadMode::kAsync);

  ProfileSearchService(const base::FilePath& profile_directory,
                       std::unique_ptr<PrefService> preferences,
                       scoped_refptr<os_crypt_async::Encryptor> encryptor,
                       PrefService& local_state,
                       signin::IdentityManager* identity_manager,
                       policy::ManagementService& management_service,
                       metrics::ProfileMetricsService& metrics_service,
                       Clients clients);
  ~ProfileSearchService();

  ProfileSearchService(const ProfileSearchService&) = delete;
  ProfileSearchService& operator=(const ProfileSearchService&) = delete;

  TemplateURLService& template_url_service();
  SearchEngineChoiceService& search_engine_choice_service();
  regional_capabilities::RegionalCapabilitiesService&
  regional_capabilities_service();

 private:
  SEQUENCE_CHECKER(sequence_checker_);
  std::unique_ptr<PrefService> preferences_;
  std::unique_ptr<regional_capabilities::RegionalCapabilitiesService>
      regional_capabilities_;
  std::unique_ptr<TemplateURLPrepopulateData::Resolver> prepopulate_resolver_;
  std::unique_ptr<SearchEngineChoiceService> search_engine_choice_;
  scoped_refptr<WebDatabaseService> database_;
  scoped_refptr<KeywordWebDataService> keyword_data_;
  std::unique_ptr<TemplateURLService> template_url_service_;
};

}

#endif

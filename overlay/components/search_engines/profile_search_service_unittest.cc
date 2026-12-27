#include "components/search_engines/profile_search_service.h"

#include <memory>
#include <utility>

#include "base/files/file_path.h"
#include "base/files/scoped_temp_dir.h"
#include "base/run_loop.h"
#include "base/test/task_environment.h"
#include "components/metrics/metrics_pref_names.h"
#include "components/metrics/profile_metrics_service.h"
#include "components/os_crypt/async/browser/test_utils.h"
#include "components/policy/core/common/management/management_service.h"
#include "components/prefs/pref_registry_simple.h"
#include "components/prefs/pref_service.h"
#include "components/prefs/pref_store.h"
#include "components/prefs/testing_pref_service.h"
#include "components/regional_capabilities/regional_capabilities_test_utils.h"
#include "components/search_engines/search_engines_test_util.h"
#include "components/search_engines/search_terms_data.h"
#include "components/search_engines/template_url.h"
#include "components/search_engines/template_url_data.h"
#include "components/search_engines/template_url_service.h"
#include "testing/gtest/include/gtest/gtest.h"

namespace search_engines {
namespace {

class ProfileSearchServiceTest : public testing::Test {
 protected:
  void SetUp() override {
    ASSERT_TRUE(directory_.CreateUniqueTempDir());
    local_state_.registry()->RegisterBooleanPref(
        metrics::prefs::kMetricsReportingEnabled, false);
    SearchEngineChoiceService::RegisterLocalStatePrefs(local_state_.registry());
  }

  std::unique_ptr<ProfileSearchService> Open(
      const base::FilePath& directory,
      ProfileSearchService::PreferenceReadMode mode) {
    auto preferences =
        ProfileSearchService::CreatePreferences(directory, {}, mode);
    if (mode == ProfileSearchService::PreferenceReadMode::kAsync) {
      task_environment_.RunUntilIdle();
    }
    ProfileSearchService::Clients clients;
    clients.regional = std::make_unique<
        regional_capabilities::FakeRegionalCapabilitiesServiceClient>();
    clients.choice = std::make_unique<FakeSearchEngineChoiceServiceClient>();
    clients.search_terms = std::make_unique<SearchTermsData>();
    auto profile = std::make_unique<ProfileSearchService>(
        directory, std::move(preferences), encryptor_, local_state_, nullptr,
        management_, metrics_, std::move(clients));
    auto& service = profile->template_url_service();
    base::RunLoop run_loop;
    auto subscription =
        service.RegisterOnLoadedCallback(run_loop.QuitClosure());
    service.Load();
    if (!service.loaded()) {
      run_loop.Run();
    }
    return profile;
  }

  base::test::TaskEnvironment task_environment_;
  scoped_refptr<os_crypt_async::Encryptor> encryptor_ =
      os_crypt_async::GetTestEncryptorForTesting();
  base::ScopedTempDir directory_;
  TestingPrefServiceSimple local_state_;
  policy::ManagementService management_{{}};
  metrics::ProfileMetricsService metrics_;
};

TEST_F(ProfileSearchServiceTest, RestoresCustomDefaultOnlyInOriginalProfile) {
  const auto profile_directory = directory_.GetPath().AppendASCII("Profile 1");
  const auto other_directory = directory_.GetPath().AppendASCII("Profile 2");
  auto profile =
      Open(profile_directory, ProfileSearchService::PreferenceReadMode::kAsync);
  auto& service = profile->template_url_service();
  TemplateURLData data;
  data.SetShortName(u"Profile Search");
  data.SetKeyword(u"profile-search.example");
  data.SetURL("https://profile-search.example/?q={searchTerms}");
  auto* engine = service.Add(std::make_unique<TemplateURL>(data));
  ASSERT_TRUE(engine);
  service.SetUserSelectedDefaultSearchProvider(engine);
  ASSERT_EQ(service.GetDefaultSearchProvider(), engine);

  TemplateURLData shortcut;
  shortcut.SetShortName(u"Profile Shortcut");
  shortcut.SetKeyword(u"profile-shortcut.example");
  shortcut.SetURL("https://profile-shortcut.example/?q={searchTerms}");
  ASSERT_TRUE(service.Add(std::make_unique<TemplateURL>(shortcut)));

  profile.reset();
  task_environment_.RunUntilIdle();
  profile = Open(profile_directory,
                 ProfileSearchService::PreferenceReadMode::kSynchronous);
  auto& restored_service = profile->template_url_service();
  const auto* restored = restored_service.GetDefaultSearchProvider();
  ASSERT_TRUE(restored);
  EXPECT_EQ(restored->keyword(), data.keyword());
  EXPECT_EQ(restored->url(), data.url());
  const auto* restored_shortcut =
      restored_service.GetTemplateURLForKeyword(shortcut.keyword());
  ASSERT_TRUE(restored_shortcut);
  EXPECT_EQ(restored_shortcut->url(), shortcut.url());

  const auto other = Open(
      other_directory, ProfileSearchService::PreferenceReadMode::kSynchronous);
  EXPECT_FALSE(
      other->template_url_service().GetTemplateURLForKeyword(data.keyword()));
  EXPECT_FALSE(other->template_url_service().GetTemplateURLForKeyword(
      shortcut.keyword()));
}

}
}

#include "chrome/browser/profiles/android/vium_profile_preferences.h"

#include <map>
#include <memory>
#include <utility>
#include <vector>

#include "base/android/application_status_listener.h"
#include "base/android/path_utils.h"
#include "base/check.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/memory/ref_counted.h"
#include "base/no_destructor.h"
#include "base/sequence_checker.h"
#include "base/task/thread_pool.h"
#include "base/values.h"
#include "chrome/browser/android/ntp/recent_tabs_page_prefs.h"
#include "chrome/browser/download/download_prompt_status.h"
#include "chrome/browser/partnerbookmarks/partner_bookmarks_shim.h"
#include "chrome/browser/policy/android/vium_policy_service_factory.h"
#include "chrome/browser/prefs/session_startup_pref.h"
#include "chrome/browser/readaloud/android/prefs.h"
#include "chrome/browser/ui/safety_hub/safety_hub_prefs.h"
#include "chrome/common/download_pref_names.h"
#include "chrome/common/feedback_pref_names.h"
#include "chrome/common/offline_error_pref_names.h"
#include "chrome/common/readaloud_pref_names.h"
#include "chrome/common/search_suggest_pref_names.h"
#include "chrome/common/usage_stats_pref_names.h"
#include "components/autofill/core/browser/permissions/autofill_policy_handler.h"
#include "components/autofill/core/browser/policy/autofill_gen_ai_settings_policy_handler.h"
#include "components/autofill/core/common/autofill_prefs.h"
#include "components/bookmarks/browser/bookmark_utils.h"
#include "components/bookmarks/common/bookmark_pref_names.h"
#include "components/bookmarks/managed/managed_bookmarks_policy_handler.h"
#include "components/content_settings/core/browser/cookie_settings.h"
#include "components/content_settings/core/browser/cookie_settings_policy_handler.h"
#include "components/content_settings/core/browser/host_content_settings_map.h"
#include "components/content_settings/core/common/pref_names.h"
#include "components/enterprise/data_controls/core/browser/data_controls_policy_handler.h"
#include "components/enterprise/data_controls/core/browser/prefs.h"
#include "components/feed/core/shared_prefs/pref_names.h"
#include "components/history/core/browser/top_sites_impl.h"
#include "components/image_fetcher/core/cache/image_cache.h"
#include "components/language/core/browser/language_prefs.h"
#include "components/ntp_tiles/custom_links_manager_impl.h"
#include "components/ntp_tiles/most_visited_sites.h"
#include "components/optimization_guide/core/feature_registry/autofill_policy_prefs.h"
#include "components/optimization_guide/core/feature_registry/enterprise_policy_value.h"
#include "components/password_manager/core/common/password_manager_pref_names.h"
#include "components/personal_context/core/personal_context_prefs.h"
#include "components/policy/core/browser/configuration_policy_handler.h"
#include "components/policy/core/browser/configuration_policy_handler_list.h"
#include "components/policy/core/browser/configuration_policy_pref_store.h"
#include "components/policy/core/browser/gen_ai_default_settings_policy_handler.h"
#include "components/policy/core/common/chrome_schema.h"
#include "components/policy/core/common/policy_map.h"
#include "components/policy/core/common/policy_pref_names.h"
#include "components/policy/core/common/policy_types.h"
#include "components/policy/policy_constants.h"
#include "components/pref_registry/pref_registry_syncable.h"
#include "components/prefs/pref_service.h"
#include "components/prefs/pref_service_factory.h"
#include "components/prefs/pref_value_map.h"
#include "components/safe_browsing/core/common/safe_browsing_policy_handler.h"
#include "components/safe_browsing/core/common/safe_browsing_prefs.h"
#include "components/subscription_eligibility/subscription_eligibility_prefs.h"
#include "components/sync/base/pref_names.h"
#include "components/translate/core/browser/translate_pref_names.h"
#include "components/translate/core/browser/translate_prefs.h"
#include "components/web_distiller/core/distilled_page_prefs.h"

namespace vium {
namespace {

constexpr char kPrintingEnabledPref[] = "printing.enabled";

class WebViewCookiePolicyHandler
    : public content_settings::CookieSettingsPolicyHandler {
 public:
  void ApplyPolicySettings(const policy::PolicyMap& policies,
                           PrefValueMap* pref_values) override {
    CookieSettingsPolicyHandler::ApplyPolicySettings(policies, pref_values);
    for (const char* key : {policy::key::kCookiesBlockedForUrls,
                            policy::key::kCookiesSessionOnlyForUrls}) {
      const base::Value* rules =
          policies.GetValue(key, base::Value::Type::LIST);
      if (rules && !rules->GetList().empty()) {
        pref_values->SetInteger(
            prefs::kCookieControlsMode,
            static_cast<int>(
                content_settings::CookieControlsMode::kBlockThirdParty));
        return;
      }
    }
  }
};

const policy::ConfigurationPolicyHandlerList& GetProfilePolicyHandlers() {
  static const base::NoDestructor<
      std::unique_ptr<policy::ConfigurationPolicyHandlerList>>
      handlers([] {
        auto result = std::make_unique<policy::ConfigurationPolicyHandlerList>(
            base::BindRepeating([](policy::PolicyHandlerParameters*) {}),
            base::BindRepeating(&policy::GetChromePolicyDetails), false, false);
        result->AddHandler(
            std::make_unique<bookmarks::ManagedBookmarksPolicyHandler>(
                policy::GetChromeSchema()));
        result->AddHandler(
            std::make_unique<data_controls::DataControlsPolicyHandler>(
                policy::key::kDataControlsRules,
                data_controls::kDataControlsRulesPref,
                policy::GetChromeSchema()));
        result->AddHandler(
            std::make_unique<safe_browsing::SafeBrowsingPolicyHandler>());
        result->AddHandler(
            std::make_unique<autofill::AutofillSettingsPolicyHandler>(
                policy::GetChromeSchema()));
        result->AddHandler(std::make_unique<autofill::AutofillPolicyHandler>());
        result->AddHandler(std::make_unique<WebViewCookiePolicyHandler>());
        result->AddHandler(std::make_unique<policy::SimplePolicyHandler>(
            policy::key::kGeminiSettings,
            optimization_guide::prefs::kGeminiSettings,
            base::Value::Type::INTEGER));
        result->AddHandler(std::make_unique<policy::SimplePolicyHandler>(
            policy::key::kAutofillPredictionSettings,
            optimization_guide::prefs::
                kAutofillPredictionImprovementsEnterprisePolicyAllowed,
            base::Value::Type::INTEGER));

        using GenAiPolicyHandler = policy::GenAiDefaultSettingsPolicyHandler;
        std::vector<GenAiPolicyHandler::GenAiPolicyDetails> gen_ai_policies;
        gen_ai_policies.emplace_back(
            policy::key::kAutofillGenAiSettings,
            optimization_guide::prefs::kFindAndFillWithGeminiSettings);
        gen_ai_policies.emplace_back(
            policy::key::kAutofillPredictionSettings,
            optimization_guide::prefs::
                kAutofillPredictionImprovementsEnterprisePolicyAllowed,
            policy::key::kAutofillGenAiSettings,
            GenAiPolicyHandler::PolicyValueToPrefMap());
        gen_ai_policies.emplace_back(
            policy::key::kGeminiSettings,
            optimization_guide::prefs::kGeminiSettings,
            GenAiPolicyHandler::PolicyValueToPrefMap({{0, 0}, {1, 0}, {2, 1}}));
        result->AddHandler(
            std::make_unique<GenAiPolicyHandler>(gen_ai_policies));
        result->AddHandler(
            std::make_unique<policy::AutofillGenAiSettingsPolicyHandler>(
                std::make_unique<GenAiPolicyHandler>(
                    std::move(gen_ai_policies))));
        result->AddHandler(std::make_unique<policy::SimplePolicyHandler>(
            policy::key::kEditBookmarksEnabled,
            bookmarks::prefs::kEditBookmarksEnabled,
            base::Value::Type::BOOLEAN));
        result->AddHandler(std::make_unique<policy::SimplePolicyHandler>(
            policy::key::kPrintingEnabled, kPrintingEnabledPref,
            base::Value::Type::BOOLEAN));
        result->AddHandler(std::make_unique<policy::SimplePolicyHandler>(
            policy::key::kPasswordManagerEnabled,
            password_manager::prefs::kCredentialsEnableService,
            base::Value::Type::BOOLEAN));
        result->AddHandler(std::make_unique<policy::SimplePolicyHandler>(
            policy::key::kTranslateEnabled,
            translate::prefs::kOfferTranslateEnabled,
            base::Value::Type::BOOLEAN));
        result->AddHandler(std::make_unique<policy::SimplePolicyHandler>(
            policy::key::kListenToThisPageEnabled,
            prefs::kListenToThisPageEnabled, base::Value::Type::BOOLEAN));
        result->AddHandler(std::make_unique<policy::SimplePolicyHandler>(
            policy::key::kAudioCaptureAllowed, prefs::kAudioCaptureAllowed,
            base::Value::Type::BOOLEAN));
        result->AddHandler(std::make_unique<policy::SimplePolicyHandler>(
            policy::key::kSearchSuggestEnabled, prefs::kSearchSuggestEnabled,
            base::Value::Type::BOOLEAN));
        result->AddHandler(std::make_unique<policy::SimplePolicyHandler>(
            policy::key::kUserFeedbackAllowed, prefs::kUserFeedbackAllowed,
            base::Value::Type::BOOLEAN));
        result->AddHandler(std::make_unique<policy::SimplePolicyHandler>(
            policy::key::kAllowDinosaurEasterEgg,
            prefs::kAllowDinosaurEasterEgg, base::Value::Type::BOOLEAN));
        result->AddHandler(std::make_unique<policy::SimplePolicyHandler>(
            policy::key::kProtectedContentIdentifiersAllowed,
            policy::policy_prefs::kProtectedContentIdentifiersAllowed,
            base::Value::Type::BOOLEAN));
        return result;
      }());
  return **handlers;
}

std::unique_ptr<PrefService> CreateProfilePreferences(
    const base::FilePath& directory) {
  auto registry = base::MakeRefCounted<user_prefs::PrefRegistrySyncable>();
  autofill::prefs::RegisterProfilePrefs(registry.get());
  personal_context::prefs::RegisterProfilePrefs(registry.get());
  registry->RegisterIntegerPref(optimization_guide::prefs::kGeminiSettings, 0);
  registry->RegisterIntegerPref(
      optimization_guide::prefs::
          kAutofillPredictionImprovementsEnterprisePolicyAllowed,
      static_cast<int>(optimization_guide::EnterprisePolicyValue::kAllow));
  registry->RegisterIntegerPref(
      optimization_guide::prefs::kFindAndFillWithGeminiSettings,
      static_cast<int>(optimization_guide::EnterprisePolicyValue::kAllow));
  bookmarks::RegisterProfilePrefs(registry.get());
  PartnerBookmarksShim::RegisterProfilePrefs(registry.get());
  RecentTabsPagePrefs::RegisterProfilePrefs(registry.get());
  SessionStartupPref::RegisterProfilePrefs(registry.get(),
                                           SessionStartupPref::DEFAULT);
  data_controls::RegisterProfilePrefs(registry.get());
  content_settings::CookieSettings::RegisterProfilePrefs(registry.get());
  HostContentSettingsMap::RegisterProfilePrefs(registry.get());
  history::TopSitesImpl::RegisterPrefs(registry.get());
  feed::prefs::RegisterFeedSharedProfilePrefs(registry.get());
  image_fetcher::ImageCache::RegisterProfilePrefs(registry.get());
  language::LanguagePrefs::RegisterProfilePrefs(registry.get());
  translate::TranslatePrefs::RegisterProfilePrefs(registry.get());
  subscription_eligibility::prefs::RegisterProfilePrefs(registry.get());
  readaloud::RegisterProfilePrefs(registry.get());
  ntp_tiles::MostVisitedSites::RegisterProfilePrefs(registry.get());
  ntp_tiles::CustomLinksManagerImpl::RegisterProfilePrefs(registry.get());
  safe_browsing::RegisterProfilePrefs(registry.get());
  RegisterSafetyHubProfilePrefs(registry.get());
  web_distiller::DistilledPagePrefs::RegisterProfilePrefs(registry.get());
  base::FilePath download_directory;
  base::android::GetDownloadsDirectory(&download_directory);
  registry->RegisterFilePathPref(prefs::kDownloadDefaultDirectory,
                                 download_directory);
  registry->RegisterFilePathPref(prefs::kSaveFileDefaultDirectory,
                                 download_directory);
  registry->RegisterBooleanPref(prefs::kPromptForDownload, false);
  registry->RegisterIntegerPref(
      prefs::kPromptForDownloadAndroid,
      static_cast<int>(DownloadPromptStatus::SHOW_INITIAL));
  registry->RegisterBooleanPref(prefs::kShowMissingSdCardErrorAndroid, true);
  registry->RegisterBooleanPref(prefs::kAutoOpenPdfEnabled, false);
  registry->RegisterBooleanPref(
      password_manager::prefs::kCredentialsEnableService, true);
  registry->RegisterBooleanPref(translate::prefs::kOfferTranslateEnabled, true);
  registry->RegisterIntegerPref(translate::prefs::kTranslateDataRegionSetting,
                                0);
  registry->RegisterBooleanPref("vium.language_preferences_migrated", false);
  registry->RegisterBooleanPref(prefs::kAudioCaptureAllowed, true);
  registry->RegisterBooleanPref(prefs::kSearchSuggestEnabled, true);
  registry->RegisterBooleanPref(prefs::kUsageStatsEnabled, false);
  registry->RegisterBooleanPref(prefs::kUserFeedbackAllowed, true);
  registry->RegisterBooleanPref(kPrintingEnabledPref, true);
  registry->RegisterBooleanPref(prefs::kAllowDinosaurEasterEgg, true);
  registry->RegisterBooleanPref(
      policy::policy_prefs::kProtectedContentIdentifiersAllowed, true);
  registry->RegisterIntegerPref(prefs::kNetworkEasterEggHighScore, 0);
  registry->RegisterBooleanPref(
      syncer::prefs::internal::kMigrateReadingListFromLocalToAccount, false);
  registry->RegisterBooleanPref(
      syncer::prefs::internal::kWipedAppsAndAppSettingsData, false);

  const auto path = directory.AppendASCII("Preferences");
  auto file_runner = base::ThreadPool::CreateSequencedTaskRunnerForResource(
      {base::MayBlock(), base::TaskPriority::USER_VISIBLE,
       base::TaskShutdownBehavior::BLOCK_SHUTDOWN},
      path);
  PrefServiceFactory factory;
  factory.SetUserPrefsFile(path, file_runner.get());
  factory.set_managed_prefs(
      base::MakeRefCounted<policy::ConfigurationPolicyPrefStore>(
          nullptr, &vium::GetLocalPolicyService(), &GetProfilePolicyHandlers(),
          policy::POLICY_LEVEL_MANDATORY));
  factory.set_recommended_prefs(
      base::MakeRefCounted<policy::ConfigurationPolicyPrefStore>(
          nullptr, &vium::GetLocalPolicyService(), &GetProfilePolicyHandlers(),
          policy::POLICY_LEVEL_RECOMMENDED));
  auto preferences = factory.Create(registry);
  autofill::prefs::MigrateDeprecatedAutofillPrefs(preferences.get());
  return preferences;
}

class LocalProfilePreferences {
 public:
  PrefService& Get(const base::FilePath& directory) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    CHECK(directory.IsAbsolute() && !directory.ReferencesParent());
    auto [entry, inserted] = preferences_.try_emplace(directory);
    if (inserted) {
      entry->second = CreateProfilePreferences(directory);
      language_preferences_.emplace(
          directory,
          std::make_unique<language::LanguagePrefs>(entry->second.get()));
    }
    return *entry->second;
  }

  web_distiller::DistilledPagePrefs& GetReaderPreferences(
      const base::FilePath& directory) {
    auto& profile_preferences = Get(directory);
    auto [entry, inserted] = reader_preferences_.try_emplace(directory);
    if (inserted) {
      entry->second = std::make_unique<web_distiller::DistilledPagePrefs>(
          &profile_preferences);
    }
    return *entry->second;
  }

 private:
  void OnApplicationStateChange(base::android::ApplicationState state) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    if (state == base::android::APPLICATION_STATE_HAS_RUNNING_ACTIVITIES) {
      return;
    }
    for (const auto& [directory, preferences] : preferences_) {
      preferences->CommitPendingWrite();
    }
  }

  SEQUENCE_CHECKER(sequence_checker_);
  std::map<base::FilePath, std::unique_ptr<PrefService>> preferences_;
  std::map<base::FilePath, std::unique_ptr<language::LanguagePrefs>>
      language_preferences_;
  std::map<base::FilePath, std::unique_ptr<web_distiller::DistilledPagePrefs>>
      reader_preferences_;
  std::unique_ptr<base::android::ApplicationStatusListener> state_listener_ =
      base::android::ApplicationStatusListener::New(base::BindRepeating(
          &LocalProfilePreferences::OnApplicationStateChange,
          base::Unretained(this)));
};

LocalProfilePreferences& GetProfiles() {
  static base::NoDestructor<LocalProfilePreferences> profiles;
  return *profiles;
}

}  // namespace

PrefService& GetLocalProfilePreferences(const base::FilePath& directory) {
  return GetProfiles().Get(directory);
}

web_distiller::DistilledPagePrefs& GetLocalDistilledPagePreferences(
    const base::FilePath& directory) {
  return GetProfiles().GetReaderPreferences(directory);
}

}  // namespace vium

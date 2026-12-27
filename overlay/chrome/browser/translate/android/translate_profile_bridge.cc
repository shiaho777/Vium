#include <ranges>
#include <string>
#include <vector>

#include "base/android/jni_string.h"
#include "base/android/scoped_java_ref.h"
#include "base/check.h"
#include "base/i18n/language_tag.h"
#include "base/i18n/tag_converters.h"
#include "base/logging.h"
#include "base/strings/strcat.h"
#include "base/strings/string_split.h"
#include "base/strings/string_util.h"
#include "chrome/browser/translate/android/translate_bridge.h"
#include "components/language/core/browser/pref_names.h"
#include "components/prefs/pref_service.h"
#include "components/strings/grit/components_locale_settings.h"
#include "components/translate/core/browser/translate_manager.h"
#include "components/translate/core/browser/translate_prefs.h"
#include "third_party/abseil-cpp/absl/container/flat_hash_set.h"
#include "third_party/icu/source/common/unicode/uloc.h"
#include "third_party/jni_zero/default_conversions.h"
#include "ui/base/l10n/l10n_util.h"

#if defined(VIUM_WEBVIEW_APK)
#include "base/i18n/icubridge/default_icu_locale.h"
#include "chrome/browser/profiles/android/vium_profile_preferences_bridge.h"
#include "components/language/core/language_model/fluent_language_model.h"
#include "components/translate/core/browser/translate_download_manager.h"
#else
#include "chrome/browser/browser_process.h"
#include "chrome/browser/language/language_model_manager_factory.h"
#include "chrome/browser/profiles/profile.h"
#include "chrome/browser/translate/chrome_translate_client.h"
#include "chrome/browser/translate/translate_service.h"
#include "components/language/core/browser/language_model.h"
#include "components/language/core/browser/language_model_manager.h"
#endif

#include "chrome/browser/language/android/translate_profile_jni/TranslateProfileBridge_jni.h"

using jni_zero::JavaRef;

namespace {

PrefService* GetPreferences(JNIEnv* env, const JavaRef<jobject>& profile) {
#if defined(VIUM_WEBVIEW_APK)
  return &vium::GetLocalLanguagePreferences(env, profile);
#else
  return Profile::FromJavaObject(profile)->GetPrefs();
#endif
}

std::string GetApplicationLocale() {
#if defined(VIUM_WEBVIEW_APK)
  return std::string(base::i18n::GetDefaultIcuLocale().tag_string());
#else
  return g_browser_process->GetApplicationLocale();
#endif
}

std::unique_ptr<translate::TranslatePrefs> CreateTranslatePrefs(
    JNIEnv* env,
    const JavaRef<jobject>& profile) {
#if defined(VIUM_WEBVIEW_APK)
  translate::TranslateDownloadManager::GetInstance()->set_application_locale(
      GetApplicationLocale());
  return std::make_unique<translate::TranslatePrefs>(
      GetPreferences(env, profile));
#else
  return ChromeTranslateClient::CreateTranslatePrefs(
      GetPreferences(env, profile));
#endif
}

std::string GetTargetLanguage(JNIEnv* env, const JavaRef<jobject>& profile) {
#if defined(VIUM_WEBVIEW_APK)
  auto prefs = CreateTranslatePrefs(env, profile);
  language::FluentLanguageModel model(GetPreferences(env, profile));
  return translate::TranslateManager::GetTargetLanguage(prefs.get(), &model);
#else
  Profile* native_profile = Profile::FromJavaObject(profile);
  language::LanguageModel* language_model =
      LanguageModelManagerFactory::GetForBrowserContext(native_profile)
          ->GetPrimaryModel();
  CHECK(language_model);
  return TranslateService::GetTargetLanguage(native_profile->GetPrefs(),
                                             language_model);
#endif
}

}  // namespace

// Returns the preferred target language to translate into for this user.
static std::string JNI_TranslateProfileBridge_GetTargetLanguage(
    JNIEnv* env,
    const JavaRef<jobject>& profile) {
  std::string target_language = GetTargetLanguage(env, profile);
  CHECK(!target_language.empty());
  return target_language;
}

// Set the default target language to translate into for this user.
static void JNI_TranslateProfileBridge_SetDefaultTargetLanguage(
    JNIEnv* env,
    const JavaRef<jobject>& profile,
    const std::string& target_language) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);
  translate_prefs->SetRecentTargetLanguage(target_language);
}

// Determines whether the given language is blocked for translation.
static bool JNI_TranslateProfileBridge_IsBlockedLanguage(
    JNIEnv* env,
    const JavaRef<jobject>& profile,
    const std::string& language_code) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);
  CHECK(translate_prefs);
  return translate_prefs->IsBlockedLanguage(language_code);
}

// Gets all languages that should always be translated as a Java List.
static std::vector<std::string>
JNI_TranslateProfileBridge_GetAlwaysTranslateLanguages(
    JNIEnv* env,
    const JavaRef<jobject>& profile) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);
  return translate_prefs->GetAlwaysTranslateLanguages();
}

// Gets all languages for which translation should not be prompted.
static std::vector<std::string>
JNI_TranslateProfileBridge_GetNeverTranslateLanguages(
    JNIEnv* env,
    const JavaRef<jobject>& profile) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);
  return translate_prefs->GetNeverTranslateLanguages();
}

// Sets the always translate state for a language.
// The always translate language list is actually a dict mapping
// source_language -> target_language.  We use the current target language when
// adding |language| to the dict.
static void JNI_TranslateProfileBridge_SetLanguageAlwaysTranslateState(
    JNIEnv* env,
    const JavaRef<jobject>& profile,
    const std::string& language_code,
    bool alwaysTranslate) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);

  if (alwaysTranslate) {
    std::string target_language = GetTargetLanguage(env, profile);
    CHECK(!target_language.empty());
    translate_prefs->AddLanguagePairToAlwaysTranslateList(language_code,
                                                          target_language);
  } else {
    translate_prefs->RemoveLanguagePairFromAlwaysTranslateList(language_code);
  }
}

// static
// Input |locales| is a comma separated locale representation that consists of
// language tags (BCP47 compliant format). Each language tag contains a language
// code and a country code or a language code only.
void TranslateBridge::PrependToAcceptLanguagesIfNecessary(
    const std::string& locales,
    std::string* accept_languages) {
  std::vector<std::string> locale_list =
      base::SplitString(locales + "," + *accept_languages, ",",
                        base::TRIM_WHITESPACE, base::SPLIT_WANT_NONEMPTY);

  absl::flat_hash_set<std::string> seen_tags;
  std::vector<std::pair<std::string, std::string>> unique_locale_list;
  for (const std::string& locale_str : locale_list) {
    char locale_ID[ULOC_FULLNAME_CAPACITY] = {};
    char language_code_buffer[ULOC_LANG_CAPACITY] = {};
    char country_code_buffer[ULOC_COUNTRY_CAPACITY] = {};

    UErrorCode error = U_ZERO_ERROR;
    uloc_forLanguageTag(locale_str.c_str(), locale_ID, ULOC_FULLNAME_CAPACITY,
                        nullptr, &error);
    if (U_FAILURE(error)) {
      LOG(ERROR) << "Ignoring invalid locale representation " << locale_str;
      continue;
    }

    error = U_ZERO_ERROR;
    uloc_getLanguage(locale_ID, language_code_buffer, ULOC_LANG_CAPACITY,
                     &error);
    if (U_FAILURE(error)) {
      LOG(ERROR) << "Ignoring invalid locale representation " << locale_str;
      continue;
    }

    error = U_ZERO_ERROR;
    uloc_getCountry(locale_ID, country_code_buffer, ULOC_COUNTRY_CAPACITY,
                    &error);
    if (U_FAILURE(error)) {
      LOG(ERROR) << "Ignoring invalid locale representation " << locale_str;
      continue;
    }

    std::string language_code(language_code_buffer);
    std::string country_code(country_code_buffer);
    std::string language_tag(language_code + "-" + country_code);

    if (bool inserted = seen_tags.insert(language_tag).second; !inserted) {
      continue;
    }

    unique_locale_list.push_back(std::make_pair(language_code, country_code));
  }

  // If language is not in the accept languages list, also add language
  // code. A language code should only be inserted after the last
  // languageTag that contains that language.
  // This will work with the IDS_ACCEPT_LANGUAGE localized strings bundled
  // with Chrome but may fail on arbitrary lists of language tags due to
  // differences in case and whitespace.
  absl::flat_hash_set<std::string> seen_languages;
  std::vector<std::string> output_list;
  for (const auto& [language_code, country_code] :
       std::views::reverse(unique_locale_list)) {
    if (seen_languages.insert(language_code).second) {
      output_list.push_back(language_code);
    }
    if (!country_code.empty()) {
      output_list.push_back(base::StrCat({language_code, "-", country_code}));
    }
  }

  std::ranges::reverse(output_list);
  *accept_languages = base::JoinString(output_list, ",");
}

static void JNI_TranslateProfileBridge_ResetAcceptLanguages(
    JNIEnv* env,
    const JavaRef<jobject>& profile,
    const std::string& default_locale) {
  std::string accept_languages(l10n_util::GetStringUTF8(IDS_ACCEPT_LANGUAGES));

  TranslateBridge::PrependToAcceptLanguagesIfNecessary(default_locale,
                                                       &accept_languages);
  GetPreferences(env, profile)
      ->SetString(language::prefs::kSelectedLanguages, accept_languages);
}

static void JNI_TranslateProfileBridge_GetChromeAcceptLanguages(
    JNIEnv* env,
    const JavaRef<jobject>& profile,
    const JavaRef<jobject>& list) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);

  std::vector<translate::TranslateLanguageInfo> languages;
  std::string app_locale = GetApplicationLocale();
  translate_prefs->GetLanguageInfoList(
      app_locale, translate_prefs->IsTranslateAllowedByPolicy(), &languages);

  for (const auto& info : languages) {
    Java_TranslateProfileBridge_addNewLanguageItemToList(
        env, list, info.code, info.display_name, info.native_display_name,
        info.supports_translate);
  }
}

static std::vector<std::string>
JNI_TranslateProfileBridge_GetUserAcceptLanguages(
    JNIEnv* env,
    const JavaRef<jobject>& profile) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);

  std::vector<base::i18n::LanguageTag> languages =
      translate_prefs->GetLanguageList();
  std::vector<std::string> language_strings;
  language_strings.reserve(languages.size());
  for (const auto& tag : languages) {
    language_strings.push_back(std::string(tag.tag_string()));
  }
  return language_strings;
}

static void JNI_TranslateProfileBridge_SetLanguageOrder(
    JNIEnv* env,
    const JavaRef<jobject>& profile,
    const std::vector<std::string>& order) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);
  translate_prefs->SetLanguageOrder(order);
}

static void JNI_TranslateProfileBridge_UpdateUserAcceptLanguages(
    JNIEnv* env,
    const JavaRef<jobject>& profile,
    const std::string& language_code,
    bool is_add) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);

  std::optional<base::i18n::LanguageTag> parsed_tag =
      base::i18n::GetLanguageTagFromString(language_code);
  if (parsed_tag) {
    if (is_add) {
      translate_prefs->AddToLanguageList(*parsed_tag, false /*force_blocked=*/);
    } else {
      translate_prefs->RemoveFromLanguageList(*parsed_tag);
    }
  }
}

static void JNI_TranslateProfileBridge_MoveAcceptLanguage(
    JNIEnv* env,
    const JavaRef<jobject>& profile,
    const std::string& language_code,
    int32_t offset) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);

  std::vector<base::i18n::LanguageTag> languages =
      translate_prefs->GetLanguageList();
  std::vector<std::string> language_strings;
  language_strings.reserve(languages.size());
  for (const auto& tag : languages) {
    language_strings.push_back(std::string(tag.tag_string()));
  }

  translate::TranslatePrefs::RearrangeSpecifier where =
      translate::TranslatePrefs::kNone;

  if (offset > 0) {
    where = translate::TranslatePrefs::kDown;
  } else {
    offset = -offset;
    where = translate::TranslatePrefs::kUp;
  }

  translate_prefs->RearrangeLanguage(language_code, where, offset,
                                     language_strings);
}

static void JNI_TranslateProfileBridge_SetLanguageBlockedState(
    JNIEnv* env,
    const JavaRef<jobject>& profile,
    const std::string& language_code,
    bool blocked) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);

  if (blocked) {
    translate_prefs->BlockLanguage(language_code);
  } else {
    translate_prefs->UnblockLanguage(language_code);
  }
}

static bool JNI_TranslateProfileBridge_GetAppLanguagePromptShown(
    JNIEnv* env,
    const JavaRef<jobject>& profile) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);
  return translate_prefs->GetAppLanguagePromptShown();
}

static void JNI_TranslateProfileBridge_SetAppLanguagePromptShown(
    JNIEnv* env,
    const JavaRef<jobject>& profile) {
  std::unique_ptr<translate::TranslatePrefs> translate_prefs =
      CreateTranslatePrefs(env, profile);
  translate_prefs->SetAppLanguagePromptShown();
}

DEFINE_JNI(TranslateProfileBridge)

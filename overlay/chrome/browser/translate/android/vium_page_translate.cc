#include <android/log.h>

#include <memory>
#include <string>
#include <utility>

#include "base/android/jni_string.h"
#include "base/android/scoped_java_ref.h"
#include "base/auto_reset.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/i18n/icubridge/default_icu_locale.h"
#include "base/i18n/tag_converters.h"
#include "base/memory/raw_ref.h"
#include "base/strings/string_util.h"
#include "chrome/browser/language/android/vium_page_translate_jni/ViumPageTranslation_jni.h"
#include "chrome/browser/profiles/android/vium_profile_preferences.h"
#include "chrome/browser/translate/android/auto_translate_snackbar_controller.h"
#include "components/language/core/browser/accept_languages_service.h"
#include "components/language/core/browser/pref_names.h"
#include "components/language/core/language_model/fluent_language_model.h"
#include "components/prefs/pref_service.h"
#include "components/translate/content/android/translate_message.h"
#include "components/translate/core/browser/language_state.h"
#include "components/translate/core/browser/translate_client.h"
#include "components/translate/core/browser/translate_download_manager.h"
#include "components/translate/core/browser/translate_driver.h"
#include "components/translate/core/browser/translate_manager.h"
#include "components/translate/core/browser/translate_ranker_impl.h"
#include "components/translate/core/common/translate_errors.h"
#include "third_party/jni_zero/common_apis.h"
#include "url/gurl.h"

namespace vium {
namespace {

thread_local bool executing_translation = false;

void LogWithoutTranslationText(const __android_log_message* message) {
  if (executing_translation && message->tag &&
      std::string_view(message->tag) == "native" &&
      message->priority < ANDROID_LOG_FATAL) {
    return;
  }
  if (__builtin_available(android 30, *)) {
    __android_log_logd_logger(message);
  }
}

class PageTranslation final : public translate::TranslateClient,
                              public translate::TranslateDriver {
 public:
  PageTranslation(const jni_zero::JavaRef<jobject>& peer,
                  const base::FilePath& directory,
                  bool incognito)
      : peer_(peer),
        prefs_(GetLocalProfilePreferences(directory)),
        accept_languages_(&*prefs_, language::prefs::kAcceptLanguages),
        model_(&*prefs_),
        ranker_(translate::TranslateRankerImpl::GetModelPath(directory),
                GURL(),
                nullptr),
        manager_(this, &ranker_, &model_),
        incognito_(incognito) {
    translate::TranslateDownloadManager::GetInstance()->set_application_locale(
        std::string(base::i18n::GetDefaultIcuLocale().tag_string()));
  }

  ~PageTranslation() override = default;

  void Navigate(int sequence, const std::string& url, bool link) {
    snackbar_.reset();
    message_.reset();
    sequence_ = sequence;
    url_ = GURL(url);
    link_ = link;
    language_ready_ = false;
    initiated_ = false;
    manual_requested_ = false;
    manager_.set_current_seq_no(sequence);
    manager_.GetLanguageState()->DidNavigate(false, true, false, {}, false);
  }

  void SetVisible(bool visible) {
    visible_ = visible;
    if (!visible) {
      snackbar_.reset();
      message_.reset();
    } else if (language_ready_ && !initiated_) {
      Initiate();
    }
  }

  void DetermineLanguage(int sequence,
                         const std::string& detected,
                         const std::string& html,
                         bool can_offer) {
    if (sequence != sequence_ || !HasCurrentPage()) {
      return;
    }
    language_ready_ = true;
    initiated_ = false;
    const std::string language =
        translate::TranslateDownloadManager::GetLanguageCode(detected);
    manager_.GetLanguageState()->LanguageDetermined(
        language.empty() ? "und" : language, can_offer,
        base::i18n::GetLanguageTagFromString(html));
    if (manual_requested_) {
      manual_requested_ = false;
      ManualTranslate();
    } else if (visible_) {
      Initiate();
    }
  }

  bool CanManuallyTranslate(bool menu_logging) {
    return HasCurrentPage() && manager_.CanManuallyTranslate(menu_logging);
  }

  bool ShouldShowManualTranslateIph() {
    auto* state = manager_.GetLanguageState();
    return base::StartsWith(state->source_language(), "en",
                            base::CompareCase::INSENSITIVE_ASCII) &&
           !GetTranslatePrefs()->ShouldForceTriggerTranslateOnEnglishPages() &&
           !state->translate_enabled();
  }

  void ManualTranslate() {
    if (!language_ready_) {
      manual_requested_ = true;
      return;
    }
    if (CanManuallyTranslate(false)) {
      manager_.ShowTranslateUI(true, true);
    }
  }

  void SetPredefinedTarget(const std::string& language, bool auto_translate) {
    if (auto tag = base::i18n::GetLanguageTagFromString(language)) {
      manager_.SetPredefinedTargetLanguage(*tag, auto_translate);
    }
  }

  void FinishTranslation(int sequence,
                         const std::string& source,
                         const std::string& target,
                         int error) {
    if (sequence != sequence_ || !HasCurrentPage() ||
        !manager_.GetLanguageState()->translation_pending()) {
      return;
    }
    auto result = static_cast<translate::TranslateErrors>(error);
    if (result < translate::TranslateErrors::NONE ||
        result >= translate::TranslateErrors::TRANSLATE_ERROR_MAX) {
      result = translate::TranslateErrors::TRANSLATION_ERROR;
    }
    manager_.PageTranslated(source, target, result);
    JNIEnv* env = jni_zero::AttachCurrentThread();
    Java_ViumPageTranslation_onTranslationFinished(env, peer_, source, target,
                                                   static_cast<int>(result));
  }

  std::string CurrentLanguage() {
    return manager_.GetLanguageState()->current_language();
  }

  std::string HtmlLanguage() {
    const auto& language = manager_.GetLanguageState()->html_root_language();
    return language ? std::string(language->tag_string()) : std::string();
  }

  bool IsPageTranslated() {
    return manager_.GetLanguageState()->IsPageTranslated();
  }

 private:
  void Initiate() {
    initiated_ = true;
    manager_.InitiateTranslation(
        manager_.GetLanguageState()->source_language());
  }

  translate::TranslateDriver* GetTranslateDriver() override { return this; }
  PrefService* GetPrefs() override { return &*prefs_; }
  std::unique_ptr<translate::TranslatePrefs> GetTranslatePrefs() override {
    return std::make_unique<translate::TranslatePrefs>(&*prefs_);
  }
  language::AcceptLanguagesService* GetAcceptLanguagesService() override {
    return &accept_languages_;
  }
  bool ShowTranslateUI(translate::TranslateStep step,
                       const std::string& source,
                       const std::string& target,
                       translate::TranslateErrors error,
                       bool from_menu) override {
    if (!visible_) {
      return false;
    }
    JNIEnv* env = jni_zero::AttachCurrentThread();
    auto window = Java_ViumPageTranslation_getWindow(env, peer_);
    if (!window) {
      return false;
    }
    if (error != translate::TranslateErrors::NONE) {
      step = translate::TRANSLATE_STEP_TRANSLATE_ERROR;
    }
    if (translate::IsAutomaticTranslationType(
            manager_.GetLanguageState()->translation_type()) &&
        step != translate::TRANSLATE_STEP_TRANSLATE_ERROR) {
      if (step == translate::TRANSLATE_STEP_AFTER_TRANSLATE) {
        if (!snackbar_) {
          snackbar_ =
              std::make_unique<translate::AutoTranslateSnackbarController>(
                  window, manager_.GetWeakPtr());
        }
        snackbar_->ShowSnackbar(target);
      }
    } else {
      if (!message_) {
        message_ = std::make_unique<translate::TranslateMessage>(
            window, manager_.GetWeakPtr(), base::BindRepeating([] {}));
      }
      message_->ShowTranslateStep(step, source, target);
    }
    manager_.GetActiveTranslateMetricsLogger()->LogUIChange(true);
    return true;
  }
  bool IsTranslatableURL(const GURL& url) override {
    return url.SchemeIsHTTPOrHTTPS();
  }
  bool IsReadingModeOpen() const override { return false; }
  bool IsLinkNavigation() override { return link_; }
  void OnTranslateEnabledChanged() override {}
  void OnIsPageTranslatedChanged() override {
    Java_ViumPageTranslation_onTranslatedStateChanged(
        jni_zero::AttachCurrentThread(), peer_);
  }
  bool UsesTranslationScript() const override { return false; }
  void TranslatePage(int sequence,
                     std::string_view script,
                     std::string_view source,
                     std::string_view target) override {
    Java_ViumPageTranslation_translateDocument(
        jni_zero::AttachCurrentThread(), peer_, sequence, std::string(source),
        std::string(target));
  }
  void RevertTranslation(int sequence) override {
    Java_ViumPageTranslation_revertDocument(jni_zero::AttachCurrentThread(),
                                            peer_, sequence);
  }
  bool IsIncognito() const override { return incognito_; }
  const std::string& GetContentsMimeType() override { return mime_type_; }
  const GURL& GetLastCommittedURL() const override { return url_; }
  const GURL& GetVisibleURL() override { return url_; }
  ukm::SourceId GetUkmSourceId() override { return ukm::kInvalidSourceId; }
  bool HasCurrentPage() const override { return url_.SchemeIsHTTPOrHTTPS(); }

  jni_zero::ScopedJavaGlobalRef<jobject> peer_;
  raw_ref<PrefService> prefs_;
  language::AcceptLanguagesService accept_languages_;
  language::FluentLanguageModel model_;
  translate::TranslateRankerImpl ranker_;
  translate::TranslateManager manager_;
  const bool incognito_;
  GURL url_;
  const std::string mime_type_ = "text/html";
  bool visible_ = false;
  bool link_ = false;
  bool language_ready_ = false;
  bool manual_requested_ = false;
  bool initiated_ = false;
  int sequence_ = 0;
  std::unique_ptr<translate::TranslateMessage> message_;
  std::unique_ptr<translate::AutoTranslateSnackbarController> snackbar_;
};

PageTranslation& FromHandle(int64_t handle) {
  return *reinterpret_cast<PageTranslation*>(handle);
}

}  // namespace

static void JNI_ViumPageTranslation_RunModelTask(
    const jni_zero::JavaRef<jobject>& task) {
  static const bool installed = [] {
    if (__builtin_available(android 30, *)) {
      __android_log_set_logger(LogWithoutTranslationText);
      return true;
    }
    return false;
  }();
  if (installed) {
    base::AutoReset<bool> scope(&executing_translation, true);
    jni_zero::RunRunnable(task);
  }
}

static int64_t JNI_ViumPageTranslation_Create(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& peer,
    const std::string& directory,
    bool incognito) {
  return reinterpret_cast<int64_t>(
      new PageTranslation(peer, base::FilePath(directory), incognito));
}

static void JNI_ViumPageTranslation_Destroy(int64_t handle) {
  delete &FromHandle(handle);
}

static void JNI_ViumPageTranslation_Navigate(int64_t handle,
                                             int32_t sequence,
                                             const std::string& url,
                                             bool link) {
  FromHandle(handle).Navigate(sequence, url, link);
}

static void JNI_ViumPageTranslation_SetVisible(int64_t handle, bool visible) {
  FromHandle(handle).SetVisible(visible);
}

static void JNI_ViumPageTranslation_DetermineLanguage(int64_t handle,
                                                      int32_t sequence,
                                                      const std::string& source,
                                                      const std::string& html,
                                                      bool can_offer) {
  FromHandle(handle).DetermineLanguage(sequence, source, html, can_offer);
}

static bool JNI_ViumPageTranslation_CanManuallyTranslate(int64_t handle,
                                                         bool menu_logging) {
  return FromHandle(handle).CanManuallyTranslate(menu_logging);
}

static bool JNI_ViumPageTranslation_ShouldShowManualTranslateIph(
    int64_t handle) {
  return FromHandle(handle).ShouldShowManualTranslateIph();
}

static void JNI_ViumPageTranslation_ManualTranslate(int64_t handle) {
  FromHandle(handle).ManualTranslate();
}

static void JNI_ViumPageTranslation_SetPredefinedTarget(
    int64_t handle,
    const std::string& target,
    bool auto_translate) {
  FromHandle(handle).SetPredefinedTarget(target, auto_translate);
}

static void JNI_ViumPageTranslation_FinishTranslation(int64_t handle,
                                                      int32_t seq,
                                                      const std::string& source,
                                                      const std::string& target,
                                                      int32_t error) {
  FromHandle(handle).FinishTranslation(seq, source, target, error);
}

static std::string JNI_ViumPageTranslation_GetCurrentLanguage(int64_t handle) {
  return FromHandle(handle).CurrentLanguage();
}

static std::string JNI_ViumPageTranslation_GetHtmlLanguage(int64_t handle) {
  return FromHandle(handle).HtmlLanguage();
}

static bool JNI_ViumPageTranslation_IsPageTranslated(int64_t handle) {
  return FromHandle(handle).IsPageTranslated();
}

}  // namespace vium

DEFINE_JNI(ViumPageTranslation)

#include <cstddef>

#include "base/android/jni_string.h"
#include "base/files/file_path.h"
#include "chrome/browser/search_engines/android/vium_profile_search_services.h"
#include "chrome/browser/ui/android/omnibox/local_autocomplete_scheme_classifier.h"
#include "components/omnibox/browser/autocomplete_input.h"
#include "components/omnibox/browser/location_bar_model_delegate.h"
#include "components/omnibox/browser/location_bar_model_impl.h"
#include "third_party/jni_zero/jni_zero.h"
#include "url/android/gurl_android.h"
#include "url/gurl.h"

class LocationBarModelAndroid final : public LocationBarModelDelegate {
 public:
  explicit LocationBarModelAndroid(const jni_zero::JavaRef<jobject>& java_model);
  ~LocationBarModelAndroid() override;

  std::u16string GetFormattedFullURL();
  std::u16string GetURLForDisplay();
  GURL GetUrlOfVisibleNavigationEntry();
  int32_t GetPageClassification(bool is_prefetch) const;

  std::u16string FormattedStringWithEquivalentMeaning(
      const GURL& url,
      const std::u16string& formatted_url) const override;
  bool GetURL(GURL* out) const override;
  bool ShouldDisplayURL() const override;
  bool ShouldPreventElision() override;
  bool IsNewTabPage() const override;
  bool IsHomePage(const GURL& url) const override;
  bool ShouldTrimDisplayUrlAfterHostName() const override;
  TemplateURLService* GetTemplateURLService() override;

 private:
  jni_zero::ScopedJavaGlobalRef<jobject> java_model_;
  LocationBarModelImpl model_;
};

#include "chrome/browser/ui/android/toolbar/location_bar_model_jni/LocationBarModel_jni.h"

namespace {
constexpr size_t kMaxUrlDisplayChars = 32 * 1024;
}

LocationBarModelAndroid::LocationBarModelAndroid(
    const jni_zero::JavaRef<jobject>& java_model)
    : java_model_(java_model), model_(this, kMaxUrlDisplayChars) {}

LocationBarModelAndroid::~LocationBarModelAndroid() = default;

std::u16string LocationBarModelAndroid::GetFormattedFullURL() {
  return model_.GetFormattedFullURL();
}

std::u16string LocationBarModelAndroid::GetURLForDisplay() {
  return model_.GetURLForDisplay();
}

GURL LocationBarModelAndroid::GetUrlOfVisibleNavigationEntry() {
  return model_.GetURL();
}

int32_t LocationBarModelAndroid::GetPageClassification(bool is_prefetch) const {
  return model_.GetPageClassification(is_prefetch);
}

std::u16string LocationBarModelAndroid::FormattedStringWithEquivalentMeaning(
    const GURL& url, const std::u16string& formatted_url) const {
  return AutocompleteInput::FormattedStringWithEquivalentMeaning(
      url, formatted_url, vium::LocalAutocompleteSchemeClassifier(), nullptr);
}

bool LocationBarModelAndroid::GetURL(GURL* out) const {
  *out = Java_LocationBarModel_getLocalPageUrl(jni_zero::AttachCurrentThread(),
                                              java_model_);
  return !out->is_empty();
}

bool LocationBarModelAndroid::ShouldDisplayURL() const {
  return !IsNewTabPage();
}

bool LocationBarModelAndroid::ShouldPreventElision() {
  return Java_LocationBarModel_shouldPreventLocalUrlElision(
      jni_zero::AttachCurrentThread(), java_model_);
}

bool LocationBarModelAndroid::IsNewTabPage() const {
  return Java_LocationBarModel_isLocalNewTabPage(jni_zero::AttachCurrentThread(),
                                                java_model_);
}

bool LocationBarModelAndroid::IsHomePage(const GURL& url) const {
  return url.spec() == Java_LocationBarModel_getLocalHomePage(
                           jni_zero::AttachCurrentThread(), java_model_);
}

bool LocationBarModelAndroid::ShouldTrimDisplayUrlAfterHostName() const {
  GURL url;
  return GetURL(&url) && url.SchemeIsHTTPOrHTTPS() &&
         Java_LocationBarModel_shouldShowOnlyLocalPageHost(
             jni_zero::AttachCurrentThread(), java_model_);
}

TemplateURLService* LocationBarModelAndroid::GetTemplateURLService() {
  const auto path = Java_LocationBarModel_getLocalSearchProfilePath(
      jni_zero::AttachCurrentThread(), java_model_);
  return path.empty() ? nullptr
                      : &vium::GetLocalTemplateUrlService(base::FilePath(path));
}

static jni_zero::JniUniquePtr<LocationBarModelAndroid>
JNI_LocationBarModel_Init(const jni_zero::JavaRef<jobject>& java_model) {
  return jni_zero::MakeUnique<LocationBarModelAndroid>(java_model);
}

DEFINE_JNI(LocationBarModel)

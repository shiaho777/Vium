#include "chrome/browser/ui/android/omnibox/local_autocomplete_scheme_classifier.h"

#include <memory>
#include <string_view>

#include "base/containers/fixed_flat_set.h"
#include "base/strings/string_util.h"
#include "components/web_distiller/core/url_constants.h"
#include "net/net_buildflags.h"
#include "third_party/jni_zero/jni_zero.h"
#include "url/url_constants.h"

#include "chrome/browser/ui/android/omnibox/input_jni/ChromeAutocompleteSchemeClassifier_jni.h"

namespace vium {
namespace {

constexpr auto kBrowserSchemes = base::MakeFixedFlatSet<std::string_view>({
    url::kAboutScheme,
    url::kBlobScheme,
    url::kContentScheme,
    url::kDataScheme,
    url::kFileScheme,
    url::kFileSystemScheme,
    url::kHttpScheme,
    url::kHttpsScheme,
    url::kJavaScriptScheme,
    web_distiller::kWebDistillerScheme,
#if BUILDFLAG(ENABLE_WEBSOCKETS)
    url::kWsScheme,
    url::kWssScheme,
#endif
    "chrome",
    "chrome-native",
    "chrome-search",
    "chrome-untrusted",
    "devtools",
    "mailto",
    "view-source",
});

constexpr auto kDeniedExternalSchemes = base::MakeFixedFlatSet<std::string_view>({
    "afp",
    "applescript",
    "disk",
    "disks",
    "hcp",
    "ie.http",
    "mk",
    "ms-help",
    "nntp",
    "res",
    "shell",
    "vbscript",
    "vnd.ms.radio",
});

}

metrics::OmniboxInputType LocalAutocompleteSchemeClassifier::GetInputTypeForScheme(
    const std::string& scheme) const {
  if (scheme.empty()) {
    return metrics::OmniboxInputType::EMPTY;
  }
  const std::string lowercase_scheme = base::ToLowerASCII(scheme);
  if (kBrowserSchemes.contains(lowercase_scheme)) {
    return metrics::OmniboxInputType::URL;
  }
  if (scheme.size() == 1 || kDeniedExternalSchemes.contains(lowercase_scheme)) {
    return metrics::OmniboxInputType::QUERY;
  }
  return metrics::OmniboxInputType::EMPTY;
}

}

static jni_zero::JniUniquePtr<AutocompleteSchemeClassifier>
JNI_ChromeAutocompleteSchemeClassifier_CreateAutocompleteClassifier(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& profile) {
  return jni_zero::MakeUnique(std::unique_ptr<AutocompleteSchemeClassifier>(
      std::make_unique<vium::LocalAutocompleteSchemeClassifier>()));
}

DEFINE_JNI(ChromeAutocompleteSchemeClassifier)

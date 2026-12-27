#ifndef CHROME_BROWSER_UI_ANDROID_OMNIBOX_LOCAL_AUTOCOMPLETE_SCHEME_CLASSIFIER_H_
#define CHROME_BROWSER_UI_ANDROID_OMNIBOX_LOCAL_AUTOCOMPLETE_SCHEME_CLASSIFIER_H_

#include "components/omnibox/browser/autocomplete_scheme_classifier.h"

namespace vium {

class LocalAutocompleteSchemeClassifier final
    : public AutocompleteSchemeClassifier {
 public:
  metrics::OmniboxInputType GetInputTypeForScheme(
      const std::string& scheme) const override;
};

}

#endif

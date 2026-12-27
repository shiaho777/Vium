#ifndef CHROME_BROWSER_UI_ANDROID_OMNIBOX_LOCAL_OMNIBOX_NAVIGATION_H_
#define CHROME_BROWSER_UI_ANDROID_OMNIBOX_LOCAL_OMNIBOX_NAVIGATION_H_

#include <optional>
#include <string>

#include "third_party/metrics_proto/omnibox_event.pb.h"
#include "url/gurl.h"

class TemplateURLService;

namespace vium {

struct LocalOmniboxNavigation {
  GURL url;
  std::u16string text;
  std::u16string keyword;
  bool search;
};

std::optional<LocalOmniboxNavigation> ClassifyLocalOmniboxText(
    const TemplateURLService& service,
    const std::u16string& text,
    metrics::OmniboxEventProto::PageClassification classification,
    bool allow_keyword);

}

#endif

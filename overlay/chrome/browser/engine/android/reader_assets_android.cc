#include <cmath>
#include <string>
#include <string_view>

#include "base/android/jni_string.h"
#include "base/base64.h"
#include "base/json/json_writer.h"
#include "base/rand_util.h"
#include "base/strings/strcat.h"
#include "base/values.h"
#include "components/resources/grit/webview_reader_resources.h"
#include "components/web_distiller/core/distillable_page_detector.h"
#include "components/web_distiller/core/distiller_options.h"
#include "components/web_distiller/core/experiments.h"
#include "components/web_distiller/core/extraction_utils.h"
#include "components/web_distiller/core/page_features.h"
#include "components/web_distiller/core/viewer.h"
#include "components/web_distiller/core/webview_reader_resources.h"
#include "url/gurl.h"

#include "chrome/browser/engine/android/reader_assets_jni/ViumReaderAssets_jni.h"

namespace vium {

static int32_t JNI_ViumReaderAssets_GetDistillabilityHeuristics() {
  return static_cast<int32_t>(web_distiller::GetDistillerHeuristicsType());
}

static std::string JNI_ViumReaderAssets_GetDistillabilityScript() {
  return web_distiller::LoadWebViewReaderResource(IDR_WEBVIEW_READER_FEATURES_JS);
}

static int32_t JNI_ViumReaderAssets_ClassifyPage(
    const std::string& url,
    bool open_graph,
    int32_t elements,
    int32_t links,
    int32_t forms,
    double score,
    double sqrt_score,
    double linear_score) {
  const GURL page_url(url);
  if (!page_url.SchemeIsHTTPOrHTTPS() || elements < 0 || links < 0 ||
      forms < 0 || links > elements || forms > elements ||
      !std::isfinite(score) || score < 0 || score > 175.955 ||
      !std::isfinite(sqrt_score) || sqrt_score < 0 || sqrt_score > 189.737 ||
      !std::isfinite(linear_score) || linear_score < 0 || linear_score > 6000) {
    return 0;
  }
  const auto features = web_distiller::CalculateDerivedFeatures(
      open_graph, page_url, elements, links, forms, score, sqrt_score,
      linear_score);
  const auto* page_model = web_distiller::DistillablePageDetector::GetNewModel();
  const auto* long_model =
      web_distiller::DistillablePageDetector::GetLongPageModel();
  const bool long_article = long_model->Classify(features);
  const bool distillable = long_article && page_model->Classify(features);
  std::string_view host = page_url.host();
  const bool excluded = host == "www.reddit.com" || host == "tools.usps.com" ||
                        host == "old.reddit.com";
  return (distillable && !excluded ? 1 : 0) | (long_article ? 2 : 0);
}

static std::string JNI_ViumReaderAssets_GetExtractionScript() {
  return web_distiller::GetDistillerScript(web_distiller::DistillerOptions());
}

static std::string JNI_ViumReaderAssets_GetViewerShell(int32_t theme,
                                                       int32_t font_family) {
  auto nonce = base::Base64Encode(base::RandBytesAsVector(16));
  auto html = web_distiller::viewer::GetArticleTemplateHtml(
      static_cast<web_distiller::mojom::Theme>(theme),
      static_cast<web_distiller::mojom::FontFamily>(font_family), nonce);
  return base::StrCat({html, "<script nonce=\"", nonce, "\">",
                      web_distiller::viewer::GetJavaScript(),
                      web_distiller::LoadWebViewReaderResource(
                          IDR_WEBVIEW_READER_ARTICLE_JS),
                      "</script>"});
}

static std::string JNI_ViumReaderAssets_GetArticleScript(
    const std::string& source_url,
    const std::string& title,
    const std::string& content,
    const std::string& direction,
    float font_scale) {
  auto source_js = base::WriteJson(base::Value(source_url)).value();
  auto content_js = base::WriteJson(base::Value(content)).value();
  return base::StrCat({
      web_distiller::viewer::GetSetTitleJs(title),
      web_distiller::viewer::GetSetTextDirectionJs(direction),
      "installReaderArticle(", source_js, ",", content_js, ");",
      web_distiller::viewer::GetDistilledPageFontScalingJs(font_scale, false),
      "hideLoadingIndicator();",
  });
}

static std::string JNI_ViumReaderAssets_GetAppearanceScript(
    int32_t theme,
    int32_t font_family,
    float font_scale,
    bool links_enabled) {
  return base::StrCat({
      web_distiller::viewer::GetDistilledPageThemeJs(
          static_cast<web_distiller::mojom::Theme>(theme)),
      web_distiller::viewer::GetDistilledPageFontFamilyJs(
          static_cast<web_distiller::mojom::FontFamily>(font_family)),
      web_distiller::viewer::GetDistilledPageFontScalingJs(font_scale, false),
      web_distiller::viewer::GetDistilledPageLinksEnabledJs(links_enabled),
  });
}

}

DEFINE_JNI(ViumReaderAssets)

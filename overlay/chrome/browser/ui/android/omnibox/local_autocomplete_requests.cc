#include <cstdint>
#include <optional>
#include <set>
#include <string>
#include <utility>
#include <vector>

#include "base/android/jni_string.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/memory/raw_ptr.h"
#include "base/memory/weak_ptr.h"
#include "base/strings/escape.h"
#include "base/strings/string_util.h"
#include "base/task/cancelable_task_tracker.h"
#include "chrome/browser/bookmarks/android/local_bookmark_model.h"
#include "chrome/browser/history/android/vium_profile_history.h"
#include "chrome/browser/search_engines/android/vium_profile_search_services.h"
#include "chrome/browser/ui/android/omnibox/local_autocomplete_scheme_classifier.h"
#include "chrome/browser/ui/android/omnibox/local_omnibox_navigation.h"
#include "components/bookmarks/browser/bookmark_model.h"
#include "components/bookmarks/browser/titled_url_match.h"
#include "components/bookmarks/browser/titled_url_node.h"
#include "components/history/core/browser/history_service.h"
#include "components/history/core/browser/history_types.h"
#include "components/omnibox/browser/autocomplete_input.h"
#include "components/omnibox/browser/omnibox_input_text.h"
#include "components/open_from_clipboard/clipboard_recent_content_generic.h"
#include "components/query_parser/query_parser.h"
#include "components/search_engines/template_url.h"
#include "components/search_engines/template_url_service.h"
#include "components/strings/grit/components_strings.h"
#include "components/url_formatter/url_formatter.h"
#include "third_party/jni_zero/default_conversions.h"
#include "third_party/jni_zero/jni_zero.h"
#include "ui/base/l10n/l10n_util.h"
#include "url/android/gurl_android.h"
#include "url/gurl.h"

namespace vium {

class LocalAutocompleteRequests {
 public:
  explicit LocalAutocompleteRequests(base::FilePath profile);
  ~LocalAutocompleteRequests();

  jni_zero::ScopedJavaLocalRef<jobject> Classify(
      JNIEnv* env,
      const std::u16string& text,
      metrics::OmniboxEventProto::PageClassification classification,
      bool allow_keyword);
  std::u16string GetKeyword(const std::u16string& text);
  void QueryBookmarks(const jni_zero::JavaRef<jobject>& caller,
                      const std::u16string& query,
                      int32_t max_matches);
  void QueryHistory(const jni_zero::JavaRef<jobject>& caller,
                    const std::u16string& text,
                    int64_t request,
                    int32_t max_matches);
  void CancelHistory();
  void QueryClipboard(const jni_zero::JavaRef<jobject>& caller, int64_t request);
  void LoadClipboard(const jni_zero::JavaRef<jobject>& match,
                     const jni_zero::JavaRef<jobject>& completion,
                     bool prefer_url);

 private:
  void OnClipboardUrl(jni_zero::ScopedJavaGlobalRef<jobject> match,
                      jni_zero::ScopedJavaGlobalRef<jobject> completion,
                      std::optional<GURL> url);
  void OnClipboardText(jni_zero::ScopedJavaGlobalRef<jobject> match,
                       jni_zero::ScopedJavaGlobalRef<jobject> completion,
                       std::optional<std::u16string> value);

  const base::FilePath profile_;
  const raw_ptr<bookmarks::BookmarkModel> bookmarks_;
  ClipboardRecentContentGeneric clipboard_;
  base::CancelableTaskTracker history_tasks_;
  base::WeakPtrFactory<LocalAutocompleteRequests> weak_factory_{this};
};

}

#include "chrome/browser/ui/android/omnibox/local_autocomplete_jni/LocalAutocompleteController_jni.h"

namespace vium {
namespace {

AutocompleteInput BuildInput(
    const std::u16string& text,
    metrics::OmniboxEventProto::PageClassification classification,
    bool allow_keyword) {
  std::u16string trimmed;
  base::TrimWhitespace(text, base::TRIM_ALL, &trimmed);
  AutocompleteInput input(trimmed, classification,
                          LocalAutocompleteSchemeClassifier());
  input.set_allow_exact_keyword_match(allow_keyword);
  return input;
}

void SendHistoryResults(const jni_zero::JavaRef<jobject>& caller,
                        int64_t request,
                        history::QueryResults results) {
  std::vector<GURL> urls;
  std::vector<std::u16string> titles;
  urls.reserve(results.size());
  titles.reserve(results.size());
  for (const auto& row : results) {
    urls.push_back(row.url());
    titles.push_back(row.title());
  }
  Java_LocalAutocompleteController_onHistoryResults(
      jni_zero::AttachCurrentThread(), caller, request, urls, titles);
}

void SendClipboardType(jni_zero::ScopedJavaGlobalRef<jobject> caller,
                       int64_t request,
                       std::set<ClipboardContentType> types) {
  bool is_url = types.contains(ClipboardContentType::URL);
  std::u16string description;
  if (is_url || types.contains(ClipboardContentType::Text)) {
    description = l10n_util::GetStringUTF16(
        is_url ? IDS_LINK_FROM_CLIPBOARD : IDS_TEXT_FROM_CLIPBOARD);
  }
  Java_LocalAutocompleteController_onClipboardType(
      jni_zero::AttachCurrentThread(), caller, request, is_url, description);
}

void FinishClipboardLoad(const jni_zero::JavaRef<jobject>& match,
                         const jni_zero::JavaRef<jobject>& completion,
                         const GURL& url,
                         const std::u16string& contents) {
  Java_LocalAutocompleteController_onClipboardContent(
      jni_zero::AttachCurrentThread(), match, completion, url, contents);
}

std::u16string FormatClipboardUrl(const GURL& url) {
  return url_formatter::FormatUrl(
      url, url_formatter::kFormatUrlOmitDefaults, base::UnescapeRule::SPACES,
      nullptr, nullptr, nullptr);
}

}

LocalAutocompleteRequests::LocalAutocompleteRequests(base::FilePath profile)
    : profile_(std::move(profile)), bookmarks_(GetLocalBookmarkModel(profile_)) {}

LocalAutocompleteRequests::~LocalAutocompleteRequests() = default;

std::optional<LocalOmniboxNavigation> ClassifyLocalOmniboxText(
    const TemplateURLService& service,
    const std::u16string& text,
    metrics::OmniboxEventProto::PageClassification classification,
    bool allow_keyword) {
  AutocompleteInput input = BuildInput(text, classification, allow_keyword);
  if (input.type() == metrics::OmniboxInputType::EMPTY) {
    return {};
  }

  if (allow_keyword) {
    AutocompleteInput keyword_input(input);
    const TemplateURL* engine =
        AutocompleteInput::GetSubstitutingTemplateURLForInput(&service,
                                                              &keyword_input);
    if (engine && !keyword_input.text().empty()) {
      GURL url = engine->GenerateSearchURL(service.search_terms_data(),
                                           keyword_input.text());
      if (url.is_valid()) {
        return LocalOmniboxNavigation{
            std::move(url), keyword_input.text(), engine->keyword(), true};
      }
    }
  }

  if (input.type() == metrics::OmniboxInputType::URL &&
      input.canonicalized_url().is_valid()) {
    return LocalOmniboxNavigation{
        input.canonicalized_url(), input.text(), std::u16string(), false};
  }

  GURL url = service.GenerateSearchURLForDefaultSearchProvider(input.text());
  if (!url.is_valid()) {
    return {};
  }
  return LocalOmniboxNavigation{
      std::move(url), input.text(), std::u16string(), true};
}

jni_zero::ScopedJavaLocalRef<jobject> LocalAutocompleteRequests::Classify(
    JNIEnv* env,
    const std::u16string& text,
    metrics::OmniboxEventProto::PageClassification classification,
    bool allow_keyword) {
  auto match = ClassifyLocalOmniboxText(GetLocalTemplateUrlService(profile_),
                                        text, classification, allow_keyword);
  if (!match) {
    return {};
  }
  return Java_LocalAutocompleteController_createNavigation(
      env, match->url, match->text, match->search, match->keyword);
}

std::u16string LocalAutocompleteRequests::GetKeyword(
    const std::u16string& text) {
  AutocompleteInput input =
      BuildInput(text, metrics::OmniboxEventProto::OTHER, true);
  const TemplateURL* engine =
      AutocompleteInput::GetSubstitutingTemplateURLForInput(
          &GetLocalTemplateUrlService(profile_), &input);
  return engine ? engine->keyword() : std::u16string();
}

void LocalAutocompleteRequests::QueryHistory(
    const jni_zero::JavaRef<jobject>& caller,
    const std::u16string& text,
    int64_t request,
    int32_t max_matches) {
  history_tasks_.TryCancelAll();
  auto* service = GetLocalHistoryService(profile_);
  if (!service) {
    SendHistoryResults(caller, request, history::QueryResults());
    return;
  }
  history::QueryOptions options;
  options.max_count = max_matches;
  service->QueryHistory(
      text, options,
      base::BindOnce(&SendHistoryResults,
                     jni_zero::ScopedJavaGlobalRef<jobject>(caller), request),
      &history_tasks_);
}

void LocalAutocompleteRequests::QueryBookmarks(
    const jni_zero::JavaRef<jobject>& caller,
    const std::u16string& query,
    int32_t max_matches) {
  if (!bookmarks_ || !bookmarks_->loaded()) {
    return;
  }
  auto matches = bookmarks_->GetBookmarksMatching(
      query, max_matches, query_parser::MatchingAlgorithm::ALWAYS_PREFIX_SEARCH);
  std::vector<GURL> urls;
  std::vector<std::u16string> titles;
  urls.reserve(matches.size());
  titles.reserve(matches.size());
  for (const auto& match : matches) {
    urls.push_back(match.node->GetTitledUrlNodeUrl());
    titles.push_back(match.node->GetTitledUrlNodeTitle());
  }
  Java_LocalAutocompleteController_onBookmarkResults(
      jni_zero::AttachCurrentThread(), caller, urls, titles);
}

void LocalAutocompleteRequests::CancelHistory() {
  history_tasks_.TryCancelAll();
}

void LocalAutocompleteRequests::QueryClipboard(
    const jni_zero::JavaRef<jobject>& caller,
    int64_t request) {
  std::set<ClipboardContentType> types = {ClipboardContentType::URL};
  if (GetLocalTemplateUrlService(profile_).GetDefaultSearchProvider()) {
    types.insert(ClipboardContentType::Text);
  }
  clipboard_.HasRecentContentFromClipboard(
      std::move(types),
      base::BindOnce(&SendClipboardType,
                     jni_zero::ScopedJavaGlobalRef<jobject>(caller), request));
}

void LocalAutocompleteRequests::LoadClipboard(
    const jni_zero::JavaRef<jobject>& match,
    const jni_zero::JavaRef<jobject>& completion,
    bool prefer_url) {
  auto target = jni_zero::ScopedJavaGlobalRef<jobject>(match);
  auto callback = jni_zero::ScopedJavaGlobalRef<jobject>(completion);
  if (prefer_url) {
    clipboard_.GetRecentURLFromClipboard(base::BindOnce(
        &LocalAutocompleteRequests::OnClipboardUrl, weak_factory_.GetWeakPtr(),
        std::move(target), std::move(callback)));
    return;
  }
  clipboard_.GetRecentTextFromClipboard(base::BindOnce(
      &LocalAutocompleteRequests::OnClipboardText, weak_factory_.GetWeakPtr(),
      std::move(target), std::move(callback)));
}

void LocalAutocompleteRequests::OnClipboardUrl(
    jni_zero::ScopedJavaGlobalRef<jobject> match,
    jni_zero::ScopedJavaGlobalRef<jobject> completion,
    std::optional<GURL> url) {
  if (url) {
    FinishClipboardLoad(match, completion, *url, FormatClipboardUrl(*url));
    return;
  }
  clipboard_.GetRecentTextFromClipboard(base::BindOnce(
      &LocalAutocompleteRequests::OnClipboardText, weak_factory_.GetWeakPtr(),
      std::move(match), std::move(completion)));
}

void LocalAutocompleteRequests::OnClipboardText(
    jni_zero::ScopedJavaGlobalRef<jobject> match,
    jni_zero::ScopedJavaGlobalRef<jobject> completion,
    std::optional<std::u16string> value) {
  std::u16string text = value ? omnibox::SanitizeTextForPaste(*value)
                              : std::u16string();
  GURL url(text);
  if (url.is_valid()) {
    text = FormatClipboardUrl(url);
  } else if (!text.empty()) {
    url = GetLocalTemplateUrlService(profile_)
              .GenerateSearchURLForDefaultSearchProvider(text);
  }
  FinishClipboardLoad(match, completion, url, text);
}

static jni_zero::JniUniquePtr<LocalAutocompleteRequests>
JNI_LocalAutocompleteController_Init(const std::string& directory) {
  return jni_zero::MakeUnique<LocalAutocompleteRequests>(
      base::FilePath(directory));
}

}

DEFINE_JNI(LocalAutocompleteController)

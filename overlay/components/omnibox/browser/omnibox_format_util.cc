// Copyright 2025 The Chromium Authors
// Use of this source code is governed by a BSD-style license that can be
// found in the LICENSE file.

#include "components/omnibox/browser/omnibox_text_util.h"

#include "base/i18n/rtl.h"
#include "base/strings/strcat.h"
#include "base/strings/string_util.h"
#include "base/strings/utf_string_conversions.h"
#include "build/build_config.h"
#include "components/contextual_tasks/public/features.h"
#include "components/omnibox/browser/autocomplete_classifier.h"
#include "components/omnibox/browser/autocomplete_match.h"
#include "components/omnibox/browser/location_bar_model_util.h"
#include "components/omnibox/browser/omnibox_client.h"
#include "components/strings/grit/components_strings.h"
#include "components/web_distiller/core/url_constants.h"
#include "components/web_distiller/core/url_utils.h"
#include "content/public/common/url_constants.h"
#include "third_party/metrics_proto/omnibox_event.pb.h"
#include "ui/base/l10n/l10n_util.h"
#include "url/gurl.h"
#include "url/url_constants.h"

namespace omnibox {

std::u16string FormatAdditionalText(std::u16string_view text) {
  if (text.empty()) {
    return std::u16string();
  }
  std::u16string adjusted_text(text);
  base::i18n::AdjustStringForLocaleDirection(&adjusted_text);
  return l10n_util::GetStringFUTF16(IDS_OMNIBOX_ADDITIONAL_TEXT_DASH_TEMPLATE,
                                    std::u16string(), adjusted_text);
}

GURL GetUrlForCopyOfUnmodifiedText(
    const GURL& navigation_entry_url,
    const GURL& contextual_tasks_inner_frame_url) {
  GURL url = navigation_entry_url;

  // Don't let users copy Reader Mode page URLs.
  // We display the original article's URL in the omnibox, so users will
  // expect that to be what is copied to the clipboard.
  if (web_distiller::url_utils::IsDistilledPage(url)) {
    url = web_distiller::url_utils::GetOriginalUrlFromDistillerUrl(url);
  }
  // Don't let users copy Contextual Task URLs. We should let them copy the
  // inner frame URL instead.
  if (!contextual_tasks_inner_frame_url.is_empty()) {
    url = contextual_tasks_inner_frame_url;
  }
  return url;
}

void AdjustTextForCopy(
    int sel_min,
    std::u16string* text,
    bool has_user_modified_text,
    bool is_keyword_selected,
    std::optional<AutocompleteMatch> current_popup_match,
    const GURL& navigation_entry_url,
    AutocompleteClassifier* autocomplete_classifier,
    ::metrics::OmniboxEventProto::PageClassification page_classification,
    const GURL& contextual_tasks_inner_frame_url,
    GURL* url_from_text,
    bool* write_url) {
  DCHECK(text);

  DCHECK(url_from_text);
  DCHECK(write_url);

  *write_url = false;

  // Do not adjust if selection did not start at the beginning of the field.
  if (sel_min != 0) {
    return;
  }

  // If the user has not modified the display text and is copying the whole URL
  // text (whether it's in the elided or unelided form), copy the omnibox
  // contents as a hyperlink to the current page.
  if (!has_user_modified_text) {
    *url_from_text = GetUrlForCopyOfUnmodifiedText(
        navigation_entry_url, contextual_tasks_inner_frame_url);
    *write_url = true;
    *text = base::UTF8ToUTF16(url_from_text->spec());
    return;
  }

  // This code early exits if the copied text looks like a search query. It's
  // not at the very top of this method, as it would interpret the intranet URL
  // "printer/path" as a search query instead of a URL.
  //
  // We can't use CurrentTextIsURL() or GetDataForURLExport() because right now
  // the user is probably holding down control to cause the copy, which will
  // screw up our calculation of the desired_tld.
  AutocompleteMatch match_from_text;
  autocomplete_classifier->Classify(*text, is_keyword_selected, true,
                                    page_classification, &match_from_text,
                                    nullptr);
  if (AutocompleteMatch::IsSearchType(match_from_text.type)) {
    return;
  }

  // Make our best GURL interpretation of |text|.
  *url_from_text = match_from_text.destination_url;

  // Get the current page GURL (or the GURL of the currently selected match).
  GURL current_page_url = navigation_entry_url;
  if (current_popup_match) {
    AutocompleteMatch current_match = *current_popup_match;
    if (!AutocompleteMatch::IsSearchType(current_match.type) &&
        current_match.destination_url.is_valid()) {
      // If the popup is open and a valid match is selected, treat that as the
      // current page, since the URL in the Omnibox will be from that match.
      current_page_url = current_match.destination_url;
    }
  }

  // If `url_from_text` looks like a "contextual tasks" display URL, then apply
  // "origin-swapping" logic to generate a valid shareable URL.
  GURL replacement_url = location_bar_model::AdjustContextualTasksURLForCopy(
      *url_from_text, contextual_tasks_inner_frame_url);
  if (replacement_url.is_valid()) {
    *url_from_text = replacement_url;
    *text = base::UTF8ToUTF16(url_from_text->spec());
    // In order for "origin-swapping" to work properly, we need to ensure that
    // callers interpret the copied text as "plain text" content.
    *write_url = false;
    return;
  }

  // If the user has altered the host piece of the omnibox text, then we cannot
  // guess at user intent, so early exit and leave |text| as-is as plain text.
  if (!current_page_url.SchemeIsHTTPOrHTTPS() ||
      !url_from_text->SchemeIsHTTPOrHTTPS() ||
      current_page_url.host() != url_from_text->host()) {
    return;
  }

  // Infer the correct scheme for the copied text, and prepend it if necessary.
  {
    const std::u16string http =
        base::StrCat({url::kHttpScheme16, url::kStandardSchemeSeparator16});
    const std::u16string https =
        base::StrCat({url::kHttpsScheme16, url::kStandardSchemeSeparator16});

    const std::u16string& current_page_url_prefix =
        current_page_url.SchemeIs(url::kHttpScheme) ? http : https;

    // Only prepend a scheme if the text doesn't already have a scheme.
    if (!base::StartsWith(*text, http, base::CompareCase::INSENSITIVE_ASCII) &&
        !base::StartsWith(*text, https, base::CompareCase::INSENSITIVE_ASCII)) {
      *text = current_page_url_prefix + *text;

      // Amend the copied URL to match the prefixed string.
      GURL::Replacements replace_scheme;
      replace_scheme.SetSchemeStr(current_page_url.scheme());
      *url_from_text = url_from_text->ReplaceComponents(replace_scheme);
    }
  }

  // If the URL derived from |text| is valid, mark |write_url| true, and modify
  // |text| to contain the canonical URL spec with non-ASCII characters escaped.
  if (url_from_text->is_valid()) {
    *write_url = true;
    *text = base::UTF8ToUTF16(url_from_text->spec());
  }
}

}  // namespace omnibox

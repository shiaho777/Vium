// Copyright 2016 The Chromium Authors
// Use of this source code is governed by a BSD-style license that can be
// found in the LICENSE file.

#include "components/browsing_data/core/history_counter_text.h"

#include "base/check.h"
#include "base/strings/utf_string_conversions.h"
#include "components/strings/grit/components_strings.h"
#include "ui/base/l10n/l10n_util.h"

namespace browsing_data {

std::u16string FormatHistoryCounterText(int64_t unique_domains_count,
                                       std::string_view most_recent_domain,
                                       bool has_synced_visits) {
  if (unique_domains_count == 0) {
    if (has_synced_visits) {
      return l10n_util::GetStringUTF16(IDS_DEL_NO_BROWSING_HISTORY_SYNC_TEXT);
    }
    return l10n_util::GetStringUTF16(IDS_DEL_NO_BROWSING_HISTORY_TEXT);
  }
  std::u16string last_visited_domain = base::UTF8ToUTF16(most_recent_domain);
  CHECK(!last_visited_domain.empty());

  unique_domains_count--;
  if (unique_domains_count > 0) {
    std::u16string domain_count_string;
    if (has_synced_visits) {
      domain_count_string = l10n_util::GetPluralStringFUTF16(
          IDS_DEL_BROWSING_HISTORY_DOMAIN_COUNT_SYNC_TEXT,
          unique_domains_count);
    } else {
      domain_count_string = l10n_util::GetPluralStringFUTF16(
          IDS_DEL_BROWSING_HISTORY_DOMAIN_COUNT_TEXT, unique_domains_count);
    }
    return l10n_util::GetStringFUTF16(
        IDS_DEL_BROWSING_HISTORY_COUNTER_MULTIPLE_DOMAINS_TEXT,
        last_visited_domain, domain_count_string);
  }

  if (has_synced_visits) {
    return l10n_util::GetStringFUTF16(
        IDS_DEL_BROWSING_HISTORY_COUNTER_SINGLE_DOMAIN_SYNC_TEXT,
        last_visited_domain);
  }
  return l10n_util::GetStringFUTF16(
      IDS_DEL_BROWSING_HISTORY_COUNTER_SINGLE_DOMAIN_TEXT, last_visited_domain);
}

}

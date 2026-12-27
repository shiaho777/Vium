// Copyright 2016 The Chromium Authors
// Use of this source code is governed by a BSD-style license that can be
// found in the LICENSE file.

#ifndef COMPONENTS_BROWSING_DATA_CORE_HISTORY_COUNTER_TEXT_H_
#define COMPONENTS_BROWSING_DATA_CORE_HISTORY_COUNTER_TEXT_H_

#include <cstdint>
#include <string>
#include <string_view>

namespace browsing_data {

std::u16string FormatHistoryCounterText(int64_t unique_domains_count,
                                       std::string_view most_recent_domain,
                                       bool has_synced_visits);

}

#endif

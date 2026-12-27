// Copyright 2023 The Chromium Authors
// Use of this source code is governed by a BSD-style license that can be
// found in the LICENSE file.

#ifndef COMPONENTS_PASSWORD_MANAGER_CORE_BROWSER_UI_PASSWORD_REUSE_CHECK_H_
#define COMPONENTS_PASSWORD_MANAGER_CORE_BROWSER_UI_PASSWORD_REUSE_CHECK_H_

#include <string>
#include <vector>

#include "components/password_manager/core/browser/password_string.h"
#include "third_party/abseil-cpp/absl/container/flat_hash_map.h"
#include "third_party/abseil-cpp/absl/container/flat_hash_set.h"

namespace password_manager {

struct PasswordReuseCredential {
  std::u16string username;
  PasswordString password;
  std::vector<std::string> signon_realms;
};

absl::flat_hash_set<PasswordString> CheckPasswordReuse(
    const std::vector<PasswordReuseCredential>& credentials,
    const absl::flat_hash_map<std::string, int>& signon_realm_to_group);

}

#endif

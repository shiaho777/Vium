#ifndef COMPONENTS_BROWSING_DATA_CORE_PASSWORD_COUNTER_DATA_H_
#define COMPONENTS_BROWSING_DATA_CORE_PASSWORD_COUNTER_DATA_H_

#include <stdint.h>

#include <string>
#include <vector>

#include "base/time/time.h"
#include "components/password_manager/core/browser/password_store/stored_credential.h"

namespace browsing_data {

struct PasswordCounterData {
  int64_t count = 0;
  std::vector<std::string> domain_examples;
};

PasswordCounterData CountPasswordData(
    std::vector<password_manager::StoredCredential> results,
    base::Time start,
    base::Time end);

}  // namespace browsing_data

#endif

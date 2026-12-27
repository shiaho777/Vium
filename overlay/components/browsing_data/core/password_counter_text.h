#ifndef COMPONENTS_BROWSING_DATA_CORE_PASSWORD_COUNTER_TEXT_H_
#define COMPONENTS_BROWSING_DATA_CORE_PASSWORD_COUNTER_TEXT_H_

#include <stdint.h>

#include <string>
#include <vector>

namespace browsing_data {

std::u16string FormatPasswordCounterText(
    int64_t profile_passwords,
    const std::vector<std::string>& profile_examples,
    bool synced,
    int64_t account_passwords,
    const std::vector<std::string>& account_examples);

}

#endif

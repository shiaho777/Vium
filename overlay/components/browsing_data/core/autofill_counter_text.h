#ifndef COMPONENTS_BROWSING_DATA_CORE_AUTOFILL_COUNTER_TEXT_H_
#define COMPONENTS_BROWSING_DATA_CORE_AUTOFILL_COUNTER_TEXT_H_

#include <stdint.h>

#include <string>

namespace browsing_data {

std::u16string FormatAutofillCounterText(int64_t num_payment_methods,
                                        int64_t num_addresses,
                                        int64_t num_suggestions,
                                        int64_t num_entities,
                                        int64_t num_suppressions);

}

#endif

#ifndef COMPONENTS_BROWSING_DATA_CORE_AUTOFILL_COUNTER_DATA_H_
#define COMPONENTS_BROWSING_DATA_CORE_AUTOFILL_COUNTER_DATA_H_

#include <stdint.h>
#include "base/time/time.h"

namespace autofill {
class PersonalDataManager;
}

namespace browsing_data {

struct AutofillProfileCounts {
  int64_t credit_cards = 0;
  int64_t addresses = 0;
};

AutofillProfileCounts CountAutofillProfileData(
    const autofill::PersonalDataManager& personal_data_manager,
    base::Time start,
    base::Time end);

}

#endif

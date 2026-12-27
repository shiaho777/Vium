#include "components/browsing_data/core/autofill_counter_data.h"

#include <algorithm>

#include "components/autofill/core/browser/data_manager/personal_data_manager.h"
#include "components/autofill/core/browser/data_model/addresses/autofill_profile.h"
#include "components/autofill/core/browser/data_model/payments/credit_card.h"

namespace browsing_data {

AutofillProfileCounts CountAutofillProfileData(
    const autofill::PersonalDataManager& personal_data_manager,
    base::Time start,
    base::Time end) {
  AutofillProfileCounts counts;
  // Credit cards.
  counts.credit_cards = std::ranges::count_if(
      personal_data_manager.payments_data_manager().GetLocalCreditCards(),
      [start, end](const autofill::CreditCard* card) {
        return (card->usage_history().modification_date() >= start &&
                card->usage_history().modification_date() < end);
      });

  // Addresses.
  counts.addresses = std::ranges::count_if(
      personal_data_manager.address_data_manager().GetProfilesByRecordType(
          autofill::AutofillProfile::RecordType::kLocalOrSyncable),
      [start, end](const autofill::AutofillProfile* address) {
        return (address->usage_history().modification_date() >= start &&
                address->usage_history().modification_date() < end);
      });

  return counts;
}

}

#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_SUGGESTIONS_PAYMENTS_CREDIT_CARD_SUGGESTION_DATA_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_SUGGESTIONS_PAYMENTS_CREDIT_CARD_SUGGESTION_DATA_H_

#include <vector>

namespace autofill {

class CreditCard;
class PaymentsDataManager;

// Returns the credit cards to suggest to the user. Those have been deduped
// and ordered by frecency with the expired cards put at the end of the
// vector.
std::vector<const CreditCard*> GetCreditCardsToSuggest(
    const PaymentsDataManager& payments_data_manager);

}

#endif

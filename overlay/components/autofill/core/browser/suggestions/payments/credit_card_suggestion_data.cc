#include "components/autofill/core/browser/suggestions/payments/credit_card_suggestion_data.h"

#include <algorithm>

#include "base/check_op.h"
#include "base/containers/span.h"
#include "base/time/time.h"
#include "components/autofill/core/browser/data_manager/payments/payments_data_manager.h"
#include "components/autofill/core/browser/data_model/payments/credit_card.h"

namespace autofill {
namespace {

// The priority ranking for deduplicating a duplicate card is:
// 1. RecordType::kMaskedServerCard
// 2. RecordType::kLocalCard
std::vector<const CreditCard*> DeduplicateCreditCardsForSuggestions(
    base::span<const CreditCard* const> cards_to_suggest) {
  std::vector<const CreditCard*> deduplicated_cards;
  for (const CreditCard* card : cards_to_suggest) {
    // Full server cards should never be suggestions, as they exist only as a
    // cached state post-fill.
    CHECK_NE(card->record_type(), CreditCard::RecordType::kFullServerCard);
    // Masked server cards are preferred over their local duplicates.
    if (!CreditCard::IsLocalCard(card) ||
        std::ranges::none_of(
            cards_to_suggest, [&card](const CreditCard* other_card) {
              return card != other_card &&
                     card->IsLocalOrServerDuplicateOf(*other_card);
            })) {
      deduplicated_cards.push_back(card);
    }
  }
  return deduplicated_cards;
}

}

std::vector<const CreditCard*> GetCreditCardsToSuggest(
    const PaymentsDataManager& payments_data_manager) {
  if (!payments_data_manager.IsAutofillPaymentMethodsEnabled()) {
    return {};
  }

  std::vector<const CreditCard*> cards_to_suggest =
      DeduplicateCreditCardsForSuggestions(
          payments_data_manager.ShouldSuggestServerPaymentMethods()
              ? payments_data_manager.GetCreditCards()
              : payments_data_manager.GetLocalCreditCards());
  // Rank the cards by ranking score (see UsageHistoryInformation for details).
  // All expired cards should be suggested last, also by ranking score.
  std::ranges::sort(
      cards_to_suggest, [comparison_time = base::Time::Now()](
                            const CreditCard* a, const CreditCard* b) {
        if (const bool a_is_expired = a->IsExpired(comparison_time);
            a_is_expired != b->IsExpired(comparison_time)) {
          return !a_is_expired;
        }
        return a->HasGreaterRankingThan(*b, comparison_time);
      });
  return cards_to_suggest;
}

}

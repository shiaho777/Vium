#include "components/autofill/core/browser/metrics/payments/payment_settings_metrics.h"

#include <string>

#include "base/metrics/histogram_functions.h"
#include "base/metrics/histogram_macros.h"
#include "base/notreached.h"
#include "base/strings/strcat.h"
#include "components/autofill/core/browser/data_model/payments/credit_card.h"
#include "components/autofill/core/browser/data_model/payments/iban.h"
#include "components/autofill/core/common/autofill_clock.h"

namespace autofill::autofill_metrics {

void LogStoredCreditCardMetrics(
    const std::vector<std::unique_ptr<CreditCard>>& local_cards,
    const std::vector<std::unique_ptr<CreditCard>>& server_cards,
    size_t server_card_count_with_card_art_image,
    base::TimeDelta disused_data_threshold) {
  size_t num_local_cards = 0;
  size_t num_local_cards_with_nickname = 0;
  size_t num_local_cards_with_invalid_number = 0;
  size_t num_server_cards = 0;
  size_t num_server_cards_with_nickname = 0;
  size_t num_disused_local_cards = 0;
  size_t num_disused_server_cards = 0;

  // Concatenate the local and server cards into one big collection of raw
  // CreditCard pointers.
  std::vector<const CreditCard*> credit_cards;
  credit_cards.reserve(local_cards.size() + server_cards.size());
  for (const auto* collection : {&local_cards, &server_cards}) {
    for (const auto& card : *collection) {
      credit_cards.push_back(card.get());
    }
  }

  // Iterate over all of the cards and gather metrics.
  const base::Time now = AutofillClock::Now();
  for (const CreditCard* card : credit_cards) {
    const base::TimeDelta time_since_last_use =
        now - card->usage_history().use_date();
    const int days_since_last_use = time_since_last_use.InDays();
    const int disused_delta =
        (time_since_last_use > disused_data_threshold) ? 1 : 0;
    UMA_HISTOGRAM_COUNTS_1000("Autofill.DaysSinceLastUse.StoredCreditCard",
                              days_since_last_use);
    switch (card->record_type()) {
      case CreditCard::RecordType::kLocalCard:
        UMA_HISTOGRAM_COUNTS_1000(
            "Autofill.DaysSinceLastUse.StoredCreditCard.Local",
            days_since_last_use);
        num_local_cards += 1;
        num_disused_local_cards += disused_delta;
        if (card->HasNonEmptyValidNickname()) {
          num_local_cards_with_nickname += 1;
        }
        if (!card->HasValidCardNumber()) {
          num_local_cards_with_invalid_number += 1;
        }
        break;
      case CreditCard::RecordType::kMaskedServerCard:
        UMA_HISTOGRAM_COUNTS_1000(
            "Autofill.DaysSinceLastUse.StoredCreditCard.Server",
            days_since_last_use);
        num_server_cards += 1;
        num_disused_server_cards += disused_delta;
        if (card->HasNonEmptyValidNickname()) {
          num_server_cards_with_nickname += 1;
        }
        break;
      // These card types are not persisted in Chrome.
      case CreditCard::RecordType::kFullServerCard:
      case CreditCard::RecordType::kVirtualCard:
        NOTREACHED();
    }
  }

  // Calculate some summary info.
  const size_t num_cards = num_local_cards + num_server_cards;
  const size_t num_disused_cards =
      num_disused_local_cards + num_disused_server_cards;

  // Log the overall counts.
  UMA_HISTOGRAM_COUNTS_1000("Autofill.StoredCreditCardCount", num_cards);
  UMA_HISTOGRAM_COUNTS_1000("Autofill.StoredCreditCardCount.Local",
                            num_local_cards);
  UMA_HISTOGRAM_COUNTS_1000("Autofill.StoredCreditCardCount.Local.WithNickname",
                            num_local_cards_with_nickname);
  UMA_HISTOGRAM_COUNTS_1000(
      "Autofill.StoredCreditCardCount.Local.WithInvalidCardNumber",
      num_local_cards_with_invalid_number);
  UMA_HISTOGRAM_COUNTS_1000("Autofill.StoredCreditCardCount.Server",
                            num_server_cards);
  UMA_HISTOGRAM_COUNTS_1000(
      "Autofill.StoredCreditCardCount.Server.WithNickname",
      num_server_cards_with_nickname);

  // For card types held by the user, log how many are disused.
  if (num_cards) {
    UMA_HISTOGRAM_COUNTS_1000("Autofill.StoredCreditCardDisusedCount",
                              num_disused_cards);
  }
  if (num_local_cards) {
    UMA_HISTOGRAM_COUNTS_1000("Autofill.StoredCreditCardDisusedCount.Local",
                              num_disused_local_cards);
  }
  if (num_server_cards) {
    UMA_HISTOGRAM_COUNTS_1000("Autofill.StoredCreditCardDisusedCount.Server",
                              num_disused_server_cards);
  }

  // Log the number of server cards that are enrolled with virtual cards.
  size_t virtual_card_enabled_card_count = std::ranges::count_if(
      server_cards, [](const std::unique_ptr<CreditCard>& card) {
        return card->virtual_card_enrollment_state() ==
               CreditCard::VirtualCardEnrollmentState::kEnrolled;
      });
  base::UmaHistogramCounts1000(
      "Autofill.StoredCreditCardCount.Server.WithVirtualCardMetadata",
      virtual_card_enabled_card_count);

  // Log the number of server cards that have valid customized art images.
  base::UmaHistogramCounts1000(
      "Autofill.StoredCreditCardCount.Server.WithCardArtImage",
      server_card_count_with_card_art_image);
}

void LogNumberOfCreditCardsDeletedForDisuse(size_t num_cards) {
  UMA_HISTOGRAM_COUNTS_1000("Autofill.CreditCardsDeletedForDisuse", num_cards);
}

void LogServerCardLinkClicked(PaymentsSigninState sync_state) {
  base::UmaHistogramEnumeration("Autofill.ServerCardLinkClicked", sync_state);
}

const char* GetMetricsSyncStateSuffix(
    PaymentsSigninState sync_state) {
  switch (sync_state) {
    case PaymentsSigninState::kSignedOut:
      return ".SignedOut";
    case PaymentsSigninState::kSignedIn:
      return ".SignedIn";
    case PaymentsSigninState::kSignedInAndWalletSyncTransportEnabled:
      return ".SignedInAndWalletSyncTransportEnabled";
    case PaymentsSigninState::kSignedInAndSyncFeatureEnabled:
      return ".SignedInAndSyncFeatureEnabled";
    case PaymentsSigninState::kSyncPaused:
      return ".SyncPaused";
    case PaymentsSigninState::kUnknown:
      return ".Unknown";
  }
}

void LogStoredIbanMetrics(
    const std::vector<std::unique_ptr<Iban>>& local_ibans,
    const std::vector<std::unique_ptr<Iban>>& server_ibans,
    base::TimeDelta disused_data_threshold) {
  auto LogStoredIban = [disused_data_threshold](
                           const std::vector<std::unique_ptr<Iban>>& ibans) {
    if (ibans.empty()) {
      return;
    }
    // Iterate over all of the IBANs and gather metrics.
    size_t num_ibans_with_nickname = 0;
    size_t num_disused_ibans = 0;
    const base::Time now = AutofillClock::Now();
    const std::string histogram_suffix =
        ibans[0]->record_type() == Iban::kLocalIban ? "Local" : "Server";
    for (const std::unique_ptr<Iban>& iban : ibans) {
      const base::TimeDelta time_since_last_use =
          now - iban->usage_history().use_date();
      if (time_since_last_use > disused_data_threshold) {
        num_disused_ibans++;
      }
      base::UmaHistogramCounts1000(
          base::StrCat(
              {"Autofill.DaysSinceLastUse.StoredIban.", histogram_suffix}),
          time_since_last_use.InDays());
      if (!iban->nickname().empty()) {
        num_ibans_with_nickname++;
      }
    }

    base::UmaHistogramCounts100(
        base::StrCat({"Autofill.StoredIbanCount.", histogram_suffix}),
        ibans.size());
    base::UmaHistogramCounts100(
        base::StrCat(
            {"Autofill.StoredIbanCount.", histogram_suffix, ".WithNickname"}),
        num_ibans_with_nickname);

    base::UmaHistogramCounts100(
        base::StrCat({"Autofill.StoredIbanDisusedCount.", histogram_suffix}),
        num_disused_ibans);
  };

  LogStoredIban(local_ibans);
  LogStoredIban(server_ibans);
  base::UmaHistogramCounts100("Autofill.StoredIbanCount",
                              local_ibans.size() + server_ibans.size());
}

void LogServerIbanLinkClicked(PaymentsSigninState sync_state) {
  base::UmaHistogramEnumeration("Autofill.ServerIbanLinkClicked", sync_state);
}

void LogBnplPrefToggled(bool enabled) {
  base::UmaHistogramBoolean("Autofill.SettingsPage.BnplToggled", enabled);
}

void LogBnplIssuersSyncedCountAtStartup(int count) {
  base::UmaHistogramCounts100("Autofill.Bnpl.IssuersSyncedCount.Startup",
                              count);
}

void LogMandatoryReauthOfferOptInDecision(
    MandatoryReauthOfferOptInDecision opt_in_decision) {
  base::UmaHistogramEnumeration(
      "Autofill.PaymentMethods.MandatoryReauth.CheckoutFlow."
      "ReauthOfferOptInDecision2",
      opt_in_decision);
}

void LogIsCreditCardBenefitsEnabledAtStartup(bool enabled) {
  base::UmaHistogramBoolean(
      "Autofill.PaymentMethods.CardBenefitsIsEnabled.Startup", enabled);
}

}

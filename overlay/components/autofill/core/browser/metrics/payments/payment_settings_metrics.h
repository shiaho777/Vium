#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_METRICS_PAYMENTS_PAYMENT_SETTINGS_METRICS_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_METRICS_PAYMENTS_PAYMENT_SETTINGS_METRICS_H_

#include <stddef.h>

#include <memory>
#include <vector>

#include "base/time/time.h"
#include "components/autofill/core/browser/metrics/payments/mandatory_reauth_metrics.h"

namespace autofill {

class CreditCard;
class Iban;

// These values are persisted to logs. Entries should not be renumbered and
// numeric values should never be reused.
enum class PaymentsSigninState {
  // The user is not signed in to Chromium.
  kSignedOut = 0,
  // The user is signed in to Chromium.
  kSignedIn = 1,
  // The user is signed in to Chromium and sync transport is active for Wallet
  // data.
  kSignedInAndWalletSyncTransportEnabled = 2,
  // The user is signed in, has enabled the sync feature and has not disabled
  // Wallet sync.
  kSignedInAndSyncFeatureEnabled = 3,
  // The user has enabled the sync feature, but has then signed out, so sync
  // is paused.
  kSyncPaused = 4,
  kUnknown = 5,
  kMaxValue = kUnknown
};

namespace autofill_metrics {

void LogStoredCreditCardMetrics(
    const std::vector<std::unique_ptr<CreditCard>>& local_cards,
    const std::vector<std::unique_ptr<CreditCard>>& server_cards,
    size_t server_card_count_with_card_art_image,
    base::TimeDelta disused_data_threshold);
void LogNumberOfCreditCardsDeletedForDisuse(size_t num_cards);
void LogServerCardLinkClicked(PaymentsSigninState sync_state);
const char* GetMetricsSyncStateSuffix(PaymentsSigninState sync_state);
void LogStoredIbanMetrics(
    const std::vector<std::unique_ptr<Iban>>& local_ibans,
    const std::vector<std::unique_ptr<Iban>>& server_ibans,
    base::TimeDelta disused_data_threshold);
void LogServerIbanLinkClicked(PaymentsSigninState sync_state);
void LogBnplPrefToggled(bool enabled);
void LogBnplIssuersSyncedCountAtStartup(int count);
void LogIsCreditCardBenefitsEnabledAtStartup(bool enabled);

}

}

#endif

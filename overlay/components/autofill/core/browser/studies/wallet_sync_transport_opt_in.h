#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_STUDIES_WALLET_SYNC_TRANSPORT_OPT_IN_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_STUDIES_WALLET_SYNC_TRANSPORT_OPT_IN_H_

class PrefService;
struct CoreAccountId;

namespace autofill {

void SetUserOptedInWalletSyncTransport(PrefService* prefs,
                                       const CoreAccountId& account_id,
                                       bool opted_in);

}

#endif

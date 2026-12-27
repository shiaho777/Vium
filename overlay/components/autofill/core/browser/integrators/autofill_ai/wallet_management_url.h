#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_INTEGRATORS_AUTOFILL_AI_WALLET_MANAGEMENT_URL_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_INTEGRATORS_AUTOFILL_AI_WALLET_MANAGEMENT_URL_H_

class GURL;

namespace autofill {

// Returns true if `url` is a valid, secure Google Wallet management URL
// (i.e. valid GURL, HTTPS scheme, Google domain, and standard port).
bool IsValidWalletManagementUrl(const GURL& url);

}

#endif

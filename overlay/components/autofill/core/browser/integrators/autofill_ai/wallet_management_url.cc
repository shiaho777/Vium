#include "components/autofill/core/browser/integrators/autofill_ai/wallet_management_url.h"

#include "components/google/core/common/google_util.h"
#include "url/gurl.h"
#include "url/url_constants.h"

namespace autofill {

bool IsValidWalletManagementUrl(const GURL& url) {
  return url.SchemeIs(url::kHttpsScheme) &&
         google_util::IsGoogleDomainUrl(
             url, google_util::ALLOW_SUBDOMAIN,
             google_util::DISALLOW_NON_STANDARD_PORTS);
}

}

#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_METRICS_PROFILE_USAGE_METRICS_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_METRICS_PROFILE_USAGE_METRICS_H_

namespace autofill {
class AutofillProfile;
namespace autofill_metrics {

void LogVerificationStatusOfNameTokensOnProfileUsage(const AutofillProfile& profile);
void LogVerificationStatusOfAddressTokensOnProfileUsage(const AutofillProfile& profile);

}
}

#endif

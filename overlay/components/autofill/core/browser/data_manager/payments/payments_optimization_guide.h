#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_DATA_MANAGER_PAYMENTS_PAYMENTS_OPTIMIZATION_GUIDE_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_DATA_MANAGER_PAYMENTS_PAYMENTS_OPTIMIZATION_GUIDE_H_

#include <string_view>

#include "components/autofill/core/browser/data_model/payments/credit_card_benefit.h"

class GURL;

namespace autofill {

class PaymentsDataManager;

class PaymentsOptimizationGuide {
 public:
  virtual ~PaymentsOptimizationGuide() = default;

  virtual void OnPaymentsDataLoaded(const PaymentsDataManager& manager) = 0;
  virtual CreditCardCategoryBenefit::BenefitCategory
  AttemptToGetEligibleCreditCardBenefitCategory(std::string_view benefit_source,
                                                const GURL& url) const = 0;
  virtual bool ShouldBlockFlatRateBenefitSuggestionLabelsForUrl(
      const GURL& url) const = 0;
};

}

#endif

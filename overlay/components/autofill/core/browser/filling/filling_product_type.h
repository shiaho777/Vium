#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_FILLING_FILLING_PRODUCT_TYPE_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_FILLING_FILLING_PRODUCT_TYPE_H_

#include "components/autofill/core/browser/suggestions/suggestion_type.h"

namespace autofill {

// GENERATED_JAVA_ENUM_PACKAGE: org.chromium.components.autofill

// These values are persisted in UMA logs. Entries should not be renumbered.
// Denotes the entity that is responsible for an Autofill behavior.
// LINT.IfChange(FillingProduct)
enum class FillingProduct {
  // kNone is used for the suggestions that do not identify any Autofill entity.
  kNone = 0,
  kAddress = 1,
  kCreditCard = 2,
  kMerchantPromoCode = 3,
  kIban = 4,
  kAutocomplete = 5,
  kPassword = 6,
  kCompose = 7,
  // DEPRECATED 8,
  kAutofillAi = 9,
  kLoyaltyCard = 10,
  kIdentityCredential = 11,
  kDataList = 12,
  kOneTimePassword = 13,
  kPasskey = 14,
  kAtMemory = 15,
  kMaxValue = kAtMemory
};
// LINT.ThenChange(//tools/metrics/histograms/metadata/autofill/enums.xml:AutofillFillingProduct)

FillingProduct GetFillingProductFromSuggestionType(SuggestionType type);

}

#endif

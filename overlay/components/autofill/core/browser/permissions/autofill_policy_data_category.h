#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_PERMISSIONS_AUTOFILL_POLICY_DATA_CATEGORY_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_PERMISSIONS_AUTOFILL_POLICY_DATA_CATEGORY_H_

namespace autofill {

// Categories of Autofill data that can be blocked or allowed on specific GURL
// patterns by enterprise policies.
// GENERATED_JAVA_ENUM_PACKAGE: org.chromium.components.autofill
// LINT.IfChange(AutofillPolicyDataCategory)
enum class AutofillPolicyDataCategory {
  // Address, name, email, phone, and profile configuration details.
  kContactInfo,
  // Credit cards, virtual cards, bank accounts, and IBANs.
  kPayments,
  // Autofill AI identity document details (e.g. passports, driver's licenses,
  // national IDs).
  kIdentityDocs,
  // Autofill AI travel/booking details (e.g. flights, vehicles).
  kTravel,
  // Autofill AI shopping details (e.g. orders, shipments).
  kShopping,
  kMaxValue = kShopping,
};
// LINT.ThenChange(//components/autofill/core/browser/permissions/autofill_policy_rules.cc:AutofillPolicyDataCategory,//components/autofill/core/browser/permissions/autofill_policy_service_unittest.cc:AutofillPolicyDataCategory)

}

#endif

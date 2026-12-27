#include "components/autofill/core/browser/form_types.h"

#include <algorithm>
#include <memory>

#include "components/autofill/core/browser/autofill_field.h"
#include "components/autofill/core/browser/form_structure.h"

namespace autofill {

bool FormHasAllCreditCardFields(const FormStructure& form_structure) {
  bool has_card_number_field = std::ranges::any_of(
      form_structure, [](const std::unique_ptr<AutofillField>& autofill_field) {
        return autofill_field->Type().GetCreditCardType() ==
               FieldType::CREDIT_CARD_NUMBER;
      });

  bool has_expiration_date_field = std::ranges::any_of(
      form_structure, [](const std::unique_ptr<AutofillField>& autofill_field) {
        return autofill_field->HasExpirationDateType();
      });

  return has_card_number_field && has_expiration_date_field;
}

}

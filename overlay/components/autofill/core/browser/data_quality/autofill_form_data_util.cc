#include "components/autofill/core/browser/data_quality/autofill_data_util.h"

#include "components/autofill/core/browser/autofill_field.h"
#include "components/autofill/core/browser/form_structure.h"

namespace autofill::data_util {

uint32_t DetermineGroups(const FormStructure& form) {
  FieldTypeSet types;
  for (const auto& field : form) {
    types.insert_all(field->Type().GetTypes());
  }
  return DetermineGroups(types);
}

}

#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_MANUAL_TESTING_IMPORT_DATA_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_MANUAL_TESTING_IMPORT_DATA_H_

#include <optional>
#include <string>
#include <vector>

#include "base/files/file_path.h"
#include "components/autofill/core/browser/data_model/addresses/autofill_profile.h"
#include "components/autofill/core/browser/data_model/autofill_ai/entity_instance.h"
#include "components/autofill/core/browser/data_model/payments/credit_card.h"

namespace autofill::manual_import {

// Util struct for storing the list of profiles, credit cards and entities to be
// imported. If any of `profiles`, `credit_cards` or `entities` are
// std::nullopt, then the data used for import is malformed, and this will cause
// an error to be logged. When any of `profiles`, `credit_cards` or `entities`
// is empty, it means that the JSON file used for import did not include the
// corresponding key. It'll be treated as valid but won't be imported so that
// existing data in the data managers isn't cleared without replacement.
struct AutofillImportData {
  std::optional<std::vector<AutofillProfile>> profiles;
  std::optional<std::vector<CreditCard>> credit_cards;
  std::optional<std::vector<EntityInstance>> entities;
};

std::optional<AutofillImportData> LoadDataFromJSONContent(
    const std::string& file_content);
std::optional<AutofillImportData> LoadDataFromFile(base::FilePath file);

}

#endif

#include "components/browsing_data/core/autofill_counter_text.h"

#include <vector>

#include "base/notreached.h"
#include "components/strings/grit/components_strings.h"
#include "ui/base/l10n/l10n_util.h"

namespace browsing_data {

std::u16string FormatAutofillCounterText(int64_t num_payment_methods,
                                        int64_t num_addresses,
                                        int64_t num_suggestions,
                                        int64_t num_entities,
                                        int64_t num_suppressions) {
  std::vector<std::u16string> displayed_strings;

  if (num_payment_methods) {
    displayed_strings.push_back(l10n_util::GetPluralStringFUTF16(
        IDS_DEL_AUTOFILL_COUNTER_PAYMENT_METHODS, num_payment_methods));
  }
  if (num_addresses) {
    displayed_strings.push_back(l10n_util::GetPluralStringFUTF16(
        IDS_DEL_AUTOFILL_COUNTER_ADDRESSES, num_addresses));
  }

  // Autocomplete suggestions, Autofill AI entities and entity suppressions
  // are not enumerated with a count. They are either shown as "Other data"
  // on their own, or appended as "and more" to the enumeration of payment
  // methods and addresses.
  if (num_suggestions + num_entities + num_suppressions > 0) {
    displayed_strings.push_back(l10n_util::GetStringUTF16(
        displayed_strings.empty() ? IDS_DEL_AUTOFILL_COUNTER_OTHER_DATA
                                  : IDS_DEL_AUTOFILL_COUNTER_AND_MORE));
  }

  // TODO(crbug.com/371539581): Exclude payment methods from this part,
  // because it can be attributed as "synced", while payment methods are
  // always local.
  std::u16string payment_methods_addresses_autocomplete_entries_part;
  switch (displayed_strings.size()) {
    case 0:
      payment_methods_addresses_autocomplete_entries_part =
          l10n_util::GetStringUTF16(IDS_DEL_AUTOFILL_COUNTER_EMPTY);
      break;
    case 1:
      payment_methods_addresses_autocomplete_entries_part =
          displayed_strings[0];
      break;
    case 2:
      payment_methods_addresses_autocomplete_entries_part =
          l10n_util::GetStringFUTF16(IDS_DEL_AUTOFILL_COUNTER_TWO_TYPES,
                                     displayed_strings[0],
                                     displayed_strings[1]);
      break;
    case 3:
      payment_methods_addresses_autocomplete_entries_part =
          l10n_util::GetStringFUTF16(
              IDS_DEL_AUTOFILL_COUNTER_THREE_TYPES, displayed_strings[0],
              displayed_strings[1], displayed_strings[2]);
      break;
    default:
      NOTREACHED();
  }

  return payment_methods_addresses_autocomplete_entries_part;
}

}

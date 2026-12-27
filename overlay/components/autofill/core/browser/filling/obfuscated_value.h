#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_FILLING_OBFUSCATED_VALUE_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_FILLING_OBFUSCATED_VALUE_H_

#include <stddef.h>

#include <string>
#include <string_view>

namespace autofill {

// Returns an obfuscated version of `value` with a fixed total length of 8
// slots. `visible_suffix_length` defines how many trailing characters (up to 4)
// remain unmasked.
std::u16string GetObfuscatedValue(std::u16string_view value,
                                  size_t visible_suffix_length = 0);

}

#endif

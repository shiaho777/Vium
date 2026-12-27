#include "components/autofill/core/browser/filling/obfuscated_value.h"

#include <algorithm>

#include "base/i18n/rtl.h"

namespace autofill {

std::u16string GetObfuscatedValue(std::u16string_view value,
                                  size_t visible_suffix_length) {
  // Same obfuscation symbol as used for credit cards - see also credit_card.h.
  //  - \u2022 - Bullet.
  //  - \u2006 - SIX-PER-EM SPACE (small space between bullets).
  //  - \u2060 - WORD-JOINER (makes obfuscated string indivisible).
  static constexpr std::u16string_view kDot = u"\u2022\u2060\u2006\u2060";
  static constexpr size_t kTargetLength = 8;

  // The total length is always fixed to `kTargetLength` (8) to prevent leaking
  // the true length of sensitive values.
  const size_t actual_visible_suffix =
      std::min({visible_suffix_length, value.size(), size_t{4}});
  const size_t num_dots = kTargetLength - actual_visible_suffix;

  std::u16string result;
  result.reserve(kDot.size() * num_dots + actual_visible_suffix);

  for (size_t i = 0; i < num_dots; ++i) {
    result.append(kDot);
  }

  if (actual_visible_suffix > 0) {
    result.append(value, value.size() - actual_visible_suffix);
  }

  // `WrapStringWithLTRFormatting` guarantees that the following passport
  // number 123456789 won't be rendered as 789** in RTL languages. It
  // forces the browser to use LTR convention.
  if (base::i18n::IsRTL()) {
    base::i18n::WrapStringWithLTRFormatting(&result);
  }

  return result;
}

}

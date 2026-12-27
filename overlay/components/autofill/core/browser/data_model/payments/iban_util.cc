#include "components/autofill/core/browser/data_model/payments/iban_util.h"

#include <stdint.h>

#include "base/check.h"
#include "base/check_op.h"
#include "base/containers/fixed_flat_map.h"
#include "base/containers/map_util.h"
#include "base/i18n/case_conversion.h"
#include "base/notreached.h"
#include "base/strings/strcat.h"
#include "base/strings/string_number_conversions.h"
#include "base/strings/string_util.h"
#include "base/strings/utf_string_conversions.h"
#include "components/autofill/core/browser/geo/country_data.h"
#include "components/autofill/core/common/autofill_prefs.h"
#include "components/autofill/core/common/autofill_regexes.h"
#include "components/autofill/core/common/credit_card_number_validation.h"

namespace autofill {
namespace {

constexpr char16_t kEllipsisDotSeparator[] = u"\u2022";
constexpr char16_t kEllipsisOneSpace[] = u"\u2006";
constexpr size_t kPrefixLength = 2;
constexpr size_t kSuffixLength = 4;

constexpr char16_t kCapitalizedIbanGeneralPattern[] =
    u"^[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}$";

// This method does the following steps:
// 1. Move the four initial characters to the end of the string.
// 2. Replace each letter in with two digits, thereby expanding the string,
//    where 'A' = 10, 'B' = 11, ..., 'Z' = 35.
// 3. Treat the converted string as decimal and get the remainder of it on
//    division by 97.
//
// The algorithm is from:
// https://en.wikipedia.org/wiki/International_Bank_Account_Number#Modulo_operation_on_IBAN
int GetRemainderOfIbanValue(const std::u16string& stripped_value) {
  // Move the four initial characters to the end of the string.
  // E.g., GB82WEST12345698765432 -> WEST12345698765432GB82
  std::string rearranged_value =
      base::UTF16ToUTF8(stripped_value.substr(4) + stripped_value.substr(0, 4));

  // Replace each letter in with two digits where 'A' = 10, 'B' = 11, ...,
  // 'Z' = 35.
  std::string iban_decimal_string;
  for (char iban_character : rearranged_value) {
    if (iban_character - 'A' >= 0 && iban_character - 'A' < 26) {
      iban_decimal_string.append(
          base::NumberToString(iban_character - 'A' + 10));
    } else {
      iban_decimal_string.push_back(iban_character);
    }
  }

  // Returns the remainder of `iban_decimal_string` on division by 97.
  // This function returns remainder of `iban_decimal_string` because of the
  // followings:
  // 1) 10^9 <= 2^32. Max int value is 2147483647 which has 10 digits, so 10^9
  //    <= 2^32.
  // 2) a % 97 < 10^2. The remainder of a given number divided by 97 must be
  // less than 10^2, otherwise, it can be divided further.
  // 3) If a, b and c are integers, then (a + b) % c = ((a % c) + b) % c.
  auto mod97 = [](std::string_view s) {
    DCHECK_LE(s.length(), 9u);
    uint32_t i = 0;
    bool success = base::StringToUint(s, &i);
    DCHECK(success);
    return i % 97;
  };
  int remainder = mod97(iban_decimal_string.substr(0, 9));
  std::string fragment = iban_decimal_string.substr(9);
  for (size_t i = 0; i < fragment.length(); i += 7) {
    remainder = mod97(base::NumberToString(remainder) + fragment.substr(i, 7));
  }
  return remainder;
}

}

bool IsValidIban(std::u16string_view value) {
  std::u16string iban_value = StripSeparatorsAndNormalizeDigits(value);
  iban_value = base::i18n::ToUpper(iban_value);
  // IBANs must be at least 15 digits and at most 33 digits long.
  if (iban_value.length() < 15 || iban_value.length() > 33) {
    return false;
  }

  // IBAN must match the regex pattern. Note that we made the IBAN uppercased,
  // so we only need to check against an uppercased pattern.
  if (!MatchesRegex<kCapitalizedIbanGeneralPattern>(iban_value)) {
    return false;
  }

  // IBAN length must match the length of IBANs in the country the IBAN is from.
  const std::string country_code = base::UTF16ToUTF8(iban_value.substr(0, 2));
  if (!IsIbanApplicableInCountry(country_code) ||
      GetLengthOfIbanCountry(GetIbanSupportedCountry(country_code)) !=
          iban_value.length()) {
    return false;
  }

  // IBAN decimal value must have a remainder of 1 when divided by 97.
  return GetRemainderOfIbanValue(iban_value) == 1;
}

std::string GetIbanCountryCode(const std::u16string& iban_value) {
  CHECK(iban_value.length() >= 2);
  return base::UTF16ToUTF8(base::ToUpperASCII(iban_value.substr(0, 2)));
}

bool IsIbanApplicableInCountry(const std::string& country_code) {
  return GetIbanSupportedCountry(country_code) !=
         IbanSupportedCountry::kUnsupported;
}

IbanSupportedCountry GetIbanSupportedCountry(
    std::string_view country_code) {
  static constexpr auto kSupportedCountryMap =
      base::MakeFixedFlatMap<FixedCountryCode, IbanSupportedCountry>({
          {"AD", IbanSupportedCountry::kAD}, {"AE", IbanSupportedCountry::kAE},
          {"AL", IbanSupportedCountry::kAL}, {"AT", IbanSupportedCountry::kAT},
          {"AZ", IbanSupportedCountry::kAZ}, {"BA", IbanSupportedCountry::kBA},
          {"BE", IbanSupportedCountry::kBE}, {"BG", IbanSupportedCountry::kBG},
          {"BH", IbanSupportedCountry::kBH}, {"BR", IbanSupportedCountry::kBR},
          {"BY", IbanSupportedCountry::kBY}, {"CH", IbanSupportedCountry::kCH},
          {"CR", IbanSupportedCountry::kCR}, {"CY", IbanSupportedCountry::kCY},
          {"CZ", IbanSupportedCountry::kCZ}, {"DE", IbanSupportedCountry::kDE},
          {"DK", IbanSupportedCountry::kDK}, {"DO", IbanSupportedCountry::kDO},
          {"EE", IbanSupportedCountry::kEE}, {"EG", IbanSupportedCountry::kEG},
          {"ES", IbanSupportedCountry::kES}, {"FI", IbanSupportedCountry::kFI},
          {"FO", IbanSupportedCountry::kFO}, {"FR", IbanSupportedCountry::kFR},
          {"GB", IbanSupportedCountry::kGB}, {"GE", IbanSupportedCountry::kGE},
          {"GI", IbanSupportedCountry::kGI}, {"GL", IbanSupportedCountry::kGL},
          {"GR", IbanSupportedCountry::kGR}, {"GT", IbanSupportedCountry::kGT},
          {"HR", IbanSupportedCountry::kHR}, {"HU", IbanSupportedCountry::kHU},
          {"IE", IbanSupportedCountry::kIE}, {"IL", IbanSupportedCountry::kIL},
          {"IQ", IbanSupportedCountry::kIQ}, {"IS", IbanSupportedCountry::kIS},
          {"IT", IbanSupportedCountry::kIT}, {"JO", IbanSupportedCountry::kJO},
          {"KW", IbanSupportedCountry::kKW}, {"KZ", IbanSupportedCountry::kKZ},
          {"LB", IbanSupportedCountry::kLB}, {"LC", IbanSupportedCountry::kLC},
          {"LI", IbanSupportedCountry::kLI}, {"LT", IbanSupportedCountry::kLT},
          {"LU", IbanSupportedCountry::kLU}, {"LV", IbanSupportedCountry::kLV},
          {"LY", IbanSupportedCountry::kLY}, {"MC", IbanSupportedCountry::kMC},
          {"MD", IbanSupportedCountry::kMD}, {"ME", IbanSupportedCountry::kME},
          {"MK", IbanSupportedCountry::kMK}, {"MR", IbanSupportedCountry::kMR},
          {"MT", IbanSupportedCountry::kMT}, {"MU", IbanSupportedCountry::kMU},
          {"NL", IbanSupportedCountry::kNL}, {"NO", IbanSupportedCountry::kNO},
          {"PK", IbanSupportedCountry::kPK}, {"PL", IbanSupportedCountry::kPL},
          {"PS", IbanSupportedCountry::kPS}, {"PT", IbanSupportedCountry::kPT},
          {"QA", IbanSupportedCountry::kQA}, {"RO", IbanSupportedCountry::kRO},
          {"RS", IbanSupportedCountry::kRS}, {"RU", IbanSupportedCountry::kRU},
          {"SA", IbanSupportedCountry::kSA}, {"SC", IbanSupportedCountry::kSC},
          {"SD", IbanSupportedCountry::kSD}, {"SE", IbanSupportedCountry::kSE},
          {"SI", IbanSupportedCountry::kSI}, {"SK", IbanSupportedCountry::kSK},
          {"SM", IbanSupportedCountry::kSM}, {"ST", IbanSupportedCountry::kST},
          {"SV", IbanSupportedCountry::kSV}, {"TL", IbanSupportedCountry::kTL},
          {"TN", IbanSupportedCountry::kTN}, {"TR", IbanSupportedCountry::kTR},
          {"UA", IbanSupportedCountry::kUA}, {"VA", IbanSupportedCountry::kVA},
          {"VG", IbanSupportedCountry::kVG}, {"XK", IbanSupportedCountry::kXK},
      });
  // Ensure every country enum (excluding kUnsupported) is registered in the
  // map.
  static_assert(kSupportedCountryMap.size() ==
                    static_cast<size_t>(IbanSupportedCountry::kMaxValue),
                "Missing IbanSupportedCountry mapping in kSupportedCountryMap");
  const IbanSupportedCountry* country =
      base::FindOrNull(kSupportedCountryMap, country_code);
  return country ? *country : IbanSupportedCountry::kUnsupported;
}

// IBAN lengths taken from:
// https://en.wikipedia.org/wiki/International_Bank_Account_Number#IBAN_formats_by_country.
size_t GetLengthOfIbanCountry(IbanSupportedCountry supported_country) {
  switch (supported_country) {
    case IbanSupportedCountry::kAD:
      return 24;
    case IbanSupportedCountry::kAE:
      return 23;
    case IbanSupportedCountry::kAL:
      return 28;
    case IbanSupportedCountry::kAT:
      return 20;
    case IbanSupportedCountry::kAZ:
      return 28;
    case IbanSupportedCountry::kBA:
      return 20;
    case IbanSupportedCountry::kBE:
      return 16;
    case IbanSupportedCountry::kBG:
      return 22;
    case IbanSupportedCountry::kBH:
      return 22;
    case IbanSupportedCountry::kBR:
      return 29;
    case IbanSupportedCountry::kBY:
      return 28;
    case IbanSupportedCountry::kCH:
      return 21;
    case IbanSupportedCountry::kCR:
      return 22;
    case IbanSupportedCountry::kCY:
      return 28;
    case IbanSupportedCountry::kCZ:
      return 24;
    case IbanSupportedCountry::kDE:
      return 22;
    case IbanSupportedCountry::kDK:
      return 18;
    case IbanSupportedCountry::kDO:
      return 28;
    case IbanSupportedCountry::kEE:
      return 20;
    case IbanSupportedCountry::kEG:
      return 29;
    case IbanSupportedCountry::kES:
      return 24;
    case IbanSupportedCountry::kFI:
      return 18;
    case IbanSupportedCountry::kFO:
      return 18;
    case IbanSupportedCountry::kFR:
      return 27;
    case IbanSupportedCountry::kGB:
      return 22;
    case IbanSupportedCountry::kGE:
      return 22;
    case IbanSupportedCountry::kGI:
      return 23;
    case IbanSupportedCountry::kGL:
      return 18;
    case IbanSupportedCountry::kGR:
      return 27;
    case IbanSupportedCountry::kGT:
      return 28;
    case IbanSupportedCountry::kHR:
      return 21;
    case IbanSupportedCountry::kHU:
      return 28;
    case IbanSupportedCountry::kIE:
      return 22;
    case IbanSupportedCountry::kIL:
      return 23;
    case IbanSupportedCountry::kIQ:
      return 23;
    case IbanSupportedCountry::kIS:
      return 26;
    case IbanSupportedCountry::kIT:
      return 27;
    case IbanSupportedCountry::kJO:
      return 30;
    case IbanSupportedCountry::kKW:
      return 30;
    case IbanSupportedCountry::kKZ:
      return 20;
    case IbanSupportedCountry::kLB:
      return 28;
    case IbanSupportedCountry::kLC:
      return 32;
    case IbanSupportedCountry::kLI:
      return 21;
    case IbanSupportedCountry::kLT:
      return 20;
    case IbanSupportedCountry::kLU:
      return 20;
    case IbanSupportedCountry::kLV:
      return 21;
    case IbanSupportedCountry::kLY:
      return 25;
    case IbanSupportedCountry::kMC:
      return 27;
    case IbanSupportedCountry::kMD:
      return 24;
    case IbanSupportedCountry::kME:
      return 22;
    case IbanSupportedCountry::kMK:
      return 19;
    case IbanSupportedCountry::kMR:
      return 27;
    case IbanSupportedCountry::kMT:
      return 31;
    case IbanSupportedCountry::kMU:
      return 30;
    case IbanSupportedCountry::kNL:
      return 18;
    case IbanSupportedCountry::kNO:
      return 15;
    case IbanSupportedCountry::kPK:
      return 24;
    case IbanSupportedCountry::kPL:
      return 28;
    case IbanSupportedCountry::kPS:
      return 29;
    case IbanSupportedCountry::kPT:
      return 25;
    case IbanSupportedCountry::kQA:
      return 29;
    case IbanSupportedCountry::kRO:
      return 24;
    case IbanSupportedCountry::kRU:
      return 33;
    case IbanSupportedCountry::kRS:
      return 22;
    case IbanSupportedCountry::kSA:
      return 24;
    case IbanSupportedCountry::kSC:
      return 31;
    case IbanSupportedCountry::kSD:
      return 18;
    case IbanSupportedCountry::kSE:
      return 24;
    case IbanSupportedCountry::kSI:
      return 19;
    case IbanSupportedCountry::kSK:
      return 24;
    case IbanSupportedCountry::kSM:
      return 27;
    case IbanSupportedCountry::kST:
      return 25;
    case IbanSupportedCountry::kSV:
      return 28;
    case IbanSupportedCountry::kTL:
      return 23;
    case IbanSupportedCountry::kTN:
      return 24;
    case IbanSupportedCountry::kTR:
      return 26;
    case IbanSupportedCountry::kUA:
      return 29;
    case IbanSupportedCountry::kVA:
      return 22;
    case IbanSupportedCountry::kVG:
      return 24;
    case IbanSupportedCountry::kXK:
      return 20;
    case IbanSupportedCountry::kUnsupported:
      NOTREACHED();
  }
}

bool ShouldShowIbanOnSettingsPage(const std::string& user_country_code,
                                  PrefService* pref_service) {
  std::string country_code = base::ToUpperASCII(user_country_code);
  return IsIbanApplicableInCountry(country_code) ||
         prefs::HasSeenIban(pref_service);
}

std::u16string GetObfuscatedIban(std::u16string_view prefix,
                                 std::u16string_view suffix) {
  if (prefix.empty() && suffix.empty()) {
    return std::u16string();
  }

  return base::StrCat({prefix, kEllipsisOneSpace,
                       kEllipsisDotSeparator, kEllipsisDotSeparator, suffix});
}

std::u16string GetObfuscatedIban(std::u16string_view iban_value) {
  if (iban_value.length() < kPrefixLength + kSuffixLength) {
    return std::u16string(iban_value);
  }

  return GetObfuscatedIban(
      iban_value.substr(0, kPrefixLength),
      iban_value.substr(iban_value.length() - kSuffixLength));
}


}

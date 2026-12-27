#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_DATA_MODEL_PAYMENTS_IBAN_UTIL_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_DATA_MODEL_PAYMENTS_IBAN_UTIL_H_

#include <stddef.h>

#include <string>
#include <string_view>

class PrefService;

namespace autofill {

// These values are persisted to logs. Entries should not be renumbered and
// numeric values should never be reused.
// Next ID: 81
enum class IbanSupportedCountry {
  kUnsupported = 0,
  kAD = 1,   // Andorra
  kAE = 2,   // United Arab Emirates
  kAL = 3,   // Albania
  kAT = 4,   // Austria
  kAZ = 5,   // Azerbaijan
  kBA = 6,   // Bosnia and Herzegovina
  kBE = 7,   // Belgium
  kBG = 8,   // Bulgaria
  kBH = 9,   // Bahrain
  kBR = 10,  // Brazil
  kBY = 11,  // Belarus
  kCH = 12,  // Switzerland
  kCR = 13,  // Costa Rica
  kCY = 14,  // Cyprus
  kCZ = 15,  // Czech Republic
  kDE = 16,  // Germany
  kDK = 17,  // Denmark
  kDO = 18,  // Dominican Republic
  kEE = 19,  // Estonia
  kEG = 20,  // Egypt
  kES = 21,  // Spain
  kFI = 22,  // Finland
  kFO = 23,  // Faroe Islands
  kFR = 24,  // France
  kGB = 25,  // United Kingdom
  kGE = 26,  // Georgia
  kGI = 27,  // Gibraltar
  kGL = 28,  // Greenland
  kGR = 29,  // Greece
  kGT = 30,  // Guatemala
  kHR = 31,  // Croatia
  kHU = 32,  // Hungary
  kIE = 79,  // Ireland
  kIL = 33,  // Israel
  kIQ = 34,  // Iraq
  kIS = 35,  // Iceland
  kIT = 36,  // Italy
  kJO = 37,  // Jordan
  kKW = 38,  // Kuwait
  kKZ = 39,  // Kazakhstan
  kLB = 40,  // Lebanon
  kLC = 41,  // Saint Lucia
  kLI = 42,  // Liechtenstein
  kLT = 43,  // Lithuania
  kLU = 44,  // Luxembourg
  kLV = 45,  // Latvia
  kLY = 46,  // Libya
  kMC = 47,  // Monaco
  kMD = 48,  // Moldova
  kME = 49,  // Montenegro
  kMK = 50,  // North Macedonia
  kMR = 51,  // Mauritania
  kMT = 52,  // Malta
  kMU = 53,  // Mauritius
  kNL = 54,  // Netherlands
  kNO = 80,  // Norway
  kPK = 55,  // Pakistan
  kPL = 56,  // Poland
  kPS = 57,  // Palestinian territories
  kPT = 58,  // Portugal
  kQA = 59,  // Qatar
  kRO = 60,  // Romania
  kRS = 61,  // Serbia
  kRU = 62,  // Russia
  kSA = 63,  // Saudi Arabia
  kSC = 64,  // Seychelles
  kSD = 65,  // Sudan
  kSE = 66,  // Sweden
  kSI = 67,  // Slovenia
  kSK = 68,  // Slovakia
  kSM = 69,  // San Marino
  kST = 70,  // São Tomé and Príncipe
  kSV = 71,  // El Salvador
  kTL = 72,  // East Timor
  kTN = 73,  // Tunisia
  kTR = 74,  // Turkey
  kUA = 75,  // Ukraine
  kVA = 76,  // Vatican City
  kVG = 77,  // Virgin Islands, British
  kXK = 78,  // Kosovo
  kMaxValue = kNO,
};

bool IsValidIban(std::u16string_view value);
std::string GetIbanCountryCode(const std::u16string& iban_value);
bool IsIbanApplicableInCountry(const std::string& country_code);
IbanSupportedCountry GetIbanSupportedCountry(std::string_view country_code);
size_t GetLengthOfIbanCountry(IbanSupportedCountry supported_country);

// Returns true if IBAN is enabled and at least one of the two conditions below
// is meet:
// 1. the user's country is relevant to IBAN.
// 2. the user has submitted an IBAN form or added an IBAN via Chrome payment
//    settings page in the past.
bool ShouldShowIbanOnSettingsPage(const std::string& user_country_code,
                                  PrefService* pref_service);

// Returns an obfuscated IBAN string using the provided prefix and suffix.
// Format: "Prefix \u2006 \u2022\u2022 Suffix"
std::u16string GetObfuscatedIban(std::u16string_view prefix,
                                 std::u16string_view suffix);

// Returns an obfuscated IBAN string by extracting the prefix (first 2 chars)
// and suffix (last 4 chars) from the full `iban_value`.
std::u16string GetObfuscatedIban(std::u16string_view iban_value);


}

#endif

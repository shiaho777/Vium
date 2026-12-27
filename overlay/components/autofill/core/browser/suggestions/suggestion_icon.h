#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_SUGGESTIONS_SUGGESTION_ICON_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_SUGGESTIONS_SUGGESTION_ICON_H_

namespace autofill {

enum class SuggestionIcon {
  // kNoIcon is kept at the top of the list.
  kNoIcon,

  // 1P Google services start
  kGmail,
  kGoogleCalendar,
  kGooglePhotos,
  // 1P Google services end

  // Address profile icons start
  kHome,
  kWork,
  // Address profile icons end

  // Generic icons start
  kAccount,
  kAndroidMessages,
  kClose,
  kCode,
  kDelete,
  kDevice,
  kEdit,
  kEmail,
  kError,
  kFlight,
  kFlightSpark,
  kGlobe,
  kGoogle,
  kGoogleMonochrome,
  kGooglePasswordManager,
  kGooglePay,
  kGoogleWallet,
  kGoogleWalletMonochrome,
  kIdCard,
  kIdCard2,
  kIdCard2Spark,
  kIdCardSpark,
  kKey,
  kLocation,
  kLocationSpark,
  kLoyaltyPrograms,
  kLoyaltyProgramsSpark,
  kMagic,
  kMailAsterisk,
  kOfferTag,
  kOpenInNew,
  kOrder,
  kOrderSpark,
  kPassport,
  kPassportSpark,
  kPenSpark,
  kPersonCheck,
  kQuestionMark,
  kRecoveryPassword,
  kSadTab,
  kScanCreditCard,
  kSettings,
  kShipment,
  kShipmentSpark,
  kSpark,
  kTextSpark,
  kUndo,
  kVehicle,
  kVehicleSpark,
  // Generic icons end

  // Payment method icons start
  kCardGeneric,
  kCardGenericSpark,
  // A vector representation of the generic card icon, which is used when a
  // vector icon is preferred over a raster image (e.g., in the AtMemory UI
  // on both Android and Desktop). In contrast, kCardGeneric maps to a raster
  // image.
  kCardGenericVector,
  kCardAmericanExpress,
  kCardDiners,
  kCardDiscover,
  kCardElo,
  kCardJCB,
  kCardMasterCard,
  kCardMir,
  kCardTroy,
  kCardUnionPay,
  kCardVerve,
  kCardVisa,
  kIban,
  kBnplGeneric,
  kBnplAffirm,
  kBnplAfterpay,
  kBnplKlarna,
  kBnplZip,
  kSaveAndFill,
  // Payment method icons end
};

}

#endif

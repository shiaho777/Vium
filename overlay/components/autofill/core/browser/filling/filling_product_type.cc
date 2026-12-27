#include "components/autofill/core/browser/filling/filling_product_type.h"

#include <utility>

#include "base/notreached.h"
#include "build/build_config.h"
#include "build/buildflag.h"

#if BUILDFLAG(IS_ANDROID)
#include "base/android/scoped_java_ref.h"
#include "components/autofill/android/main_autofill_jni_headers/FillingProductBridge_jni.h"
#endif

namespace autofill {

FillingProduct GetFillingProductFromSuggestionType(SuggestionType type) {
  switch (type) {
    case SuggestionType::kAddressEntry:
    case SuggestionType::kAddressEntryOnTyping:
    case SuggestionType::kAddressFieldByFieldFilling:
    case SuggestionType::kDevtoolsTestAddressByCountry:
    case SuggestionType::kDevtoolsTestAddressEntry:
    case SuggestionType::kDevtoolsTestAddresses:
    case SuggestionType::kManageAddress:
      return FillingProduct::kAddress;
    case SuggestionType::kBnplEntry:
    case SuggestionType::kCreditCardEntry:
    case SuggestionType::kManageCreditCard:
    case SuggestionType::kMaximizeCreditCardBenefitsEntry:
    case SuggestionType::kSaveAndFillCreditCardEntry:
    case SuggestionType::kScanCreditCard:
    case SuggestionType::kVirtualCreditCardEntry:
      return FillingProduct::kCreditCard;
    case SuggestionType::kMerchantPromoCodeEntry:
    case SuggestionType::kManageOffers:
      return FillingProduct::kMerchantPromoCode;
    case SuggestionType::kIbanEntry:
    case SuggestionType::kManageIban:
      return FillingProduct::kIban;
    case SuggestionType::kAutocompleteEntry:
      return FillingProduct::kAutocomplete;
    case SuggestionType::kAccountStoragePasswordEntry:
    case SuggestionType::kAllSavedPasswordsEntry:
    case SuggestionType::kBackupPasswordEntry:
    case SuggestionType::kFillPassword:
    case SuggestionType::kFreeformFooter:
    case SuggestionType::kGeneratePasswordEntry:
    case SuggestionType::kPasswordEntry:
    case SuggestionType::kPasswordFieldByFieldFilling:
    case SuggestionType::kPendingStateSignin:
    case SuggestionType::kPendingStateTrustedVaultError:
    case SuggestionType::kTroubleSigningInEntry:
    case SuggestionType::kViewPasswordDetails:
      return FillingProduct::kPassword;
    case SuggestionType::kComposeDisable:
    case SuggestionType::kComposeGoToSettings:
    case SuggestionType::kComposeNeverShowOnThisSiteAgain:
    case SuggestionType::kComposeProactiveNudge:
    case SuggestionType::kComposeResumeNudge:
    case SuggestionType::kComposeSavedStateNotification:
      return FillingProduct::kCompose;
    case SuggestionType::kDatalistEntry:
      return FillingProduct::kDataList;
    case SuggestionType::kAtMemoryAiDisclosure:
    case SuggestionType::kAtMemoryGenericError:
    case SuggestionType::kAtMemoryInactivityNudge:
    case SuggestionType::kAtMemoryNoConnection:
    case SuggestionType::kAtMemoryOpenGemini:
    case SuggestionType::kAtMemorySearchAffordance:
    case SuggestionType::kAtMemoryShortcutSettingsPromo:
    case SuggestionType::kAutocompleteAtMemoryButton:
    case SuggestionType::kBnplFootnote:
    case SuggestionType::kInsecureContextPaymentDisabledMessage:
    case SuggestionType::kLoadingThrobber:
    case SuggestionType::kPersonalContextNotice:
    case SuggestionType::kSeparator:
    case SuggestionType::kTitle:
    case SuggestionType::kUndo:
      return FillingProduct::kNone;
    case SuggestionType::kAutofillAiOtherOrders:
    case SuggestionType::kAutofillAiOtherShipments:
    case SuggestionType::kAutofillAiPrivateInferenceNotice:
    case SuggestionType::kAutofillAiSourceAttribution:
    case SuggestionType::kFetchingAmbientData:
    case SuggestionType::kFillAutofillAi:
    case SuggestionType::kManageAutofillAi:
    case SuggestionType::kManageAutofillAiIdentityDocs:
    case SuggestionType::kManageAutofillAiShopping:
    case SuggestionType::kManageAutofillAiTravel:
    case SuggestionType::kRemoveAutofillAi:
      return FillingProduct::kAutofillAi;
    case SuggestionType::kAllLoyaltyCardsEntry:
    case SuggestionType::kLoyaltyCardEntry:
    case SuggestionType::kManageLoyaltyCard:
      return FillingProduct::kLoyaltyCard;
    case SuggestionType::kIdentityCredential:
      return FillingProduct::kIdentityCredential;
    case SuggestionType::kGmailOneTimePasswordEntry:
    case SuggestionType::kOneTimePasswordEntry:
    case SuggestionType::kOpenGmailForOtps:
      return FillingProduct::kOneTimePassword;
    case SuggestionType::kAtMemoryFetching:
    case SuggestionType::kAtMemorySearchResult:
    case SuggestionType::kAtMemorySourceAttribution:
    case SuggestionType::kManageEnhancedAutofill:
      return FillingProduct::kAtMemory;
    case SuggestionType::kWebauthnCredential:
    case SuggestionType::kWebauthnPasskeyQrCode:
    case SuggestionType::kWebauthnSignInWithAnotherDevice:
      return FillingProduct::kPasskey;
  }
  NOTREACHED();
}

#if BUILDFLAG(IS_ANDROID)
static int32_t JNI_FillingProductBridge_GetFillingProductFromSuggestionType(
    JNIEnv* env,
    int32_t type) {
  SuggestionType suggestion_type = static_cast<SuggestionType>(type);
  return std::to_underlying(
      GetFillingProductFromSuggestionType(suggestion_type));
}
#endif

}

#if BUILDFLAG(IS_ANDROID)
DEFINE_JNI(FillingProductBridge)
#endif

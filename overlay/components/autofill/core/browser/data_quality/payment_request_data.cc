#include "components/autofill/core/browser/data_quality/payment_request_data.h"

#include "components/autofill/core/common/credit_card_network_identifiers.h"
#include "components/autofill/core/common/credit_card_number_validation.h"
#include "components/grit/components_scaled_resources.h"
#include "components/strings/grit/components_strings.h"

namespace autofill::data_util {
namespace {

// Mappings from Chrome card networks to Payment Request API basic card payment
// spec networks and icons. Note that "generic" is not in the spec.
// https://w3c.github.io/webpayments-methods-card/#method-id

constexpr PaymentRequestData kPaymentRequestData[]{
    {kAmericanExpressCard, "amex", IDR_AUTOFILL_METADATA_CC_AMEX_NEW,
     IDS_AUTOFILL_CC_AMEX},
    {kDinersCard, "diners", IDR_AUTOFILL_METADATA_CC_DINERS,
     IDS_AUTOFILL_CC_DINERS},
    {kDiscoverCard, "discover", IDR_AUTOFILL_METADATA_CC_DISCOVER,
     IDS_AUTOFILL_CC_DISCOVER},
    {kEloCard, "elo", IDR_AUTOFILL_METADATA_CC_ELO, IDS_AUTOFILL_CC_ELO},
    {kJCBCard, "jcb", IDR_AUTOFILL_METADATA_CC_JCB, IDS_AUTOFILL_CC_JCB},
    {kMasterCard, "mastercard", IDR_AUTOFILL_METADATA_CC_MASTERCARD,
     IDS_AUTOFILL_CC_MASTERCARD},
    {kMirCard, "mir", IDR_AUTOFILL_METADATA_CC_MIR, IDS_AUTOFILL_CC_MIR},
    {kTroyCard, "troy", IDR_AUTOFILL_METADATA_CC_TROY, IDS_AUTOFILL_CC_TROY},
    {kUnionPay, "unionpay", IDR_AUTOFILL_METADATA_CC_UNIONPAY,
     IDS_AUTOFILL_CC_UNION_PAY},
    {kVerveCard, "verve", IDR_AUTOFILL_METADATA_CC_VERVE,
     IDS_AUTOFILL_CC_VERVE},
    {kVisaCard, "visa", IDR_AUTOFILL_METADATA_CC_VISA, IDS_AUTOFILL_CC_VISA},
};

constexpr PaymentRequestData kGenericPaymentRequestData = {
    kGenericCard, "generic", IDR_AUTOFILL_METADATA_CC_GENERIC,
    IDS_AUTOFILL_CC_GENERIC};

}

const PaymentRequestData& GetPaymentRequestData(
    std::string_view issuer_network) {
  for (const PaymentRequestData& data : kPaymentRequestData) {
    if (issuer_network == data.issuer_network) {
      return data;
    }
  }
  return kGenericPaymentRequestData;
}

const char* GetIssuerNetworkForBasicCardIssuerNetwork(
    std::string_view basic_card_issuer_network) {
  for (const PaymentRequestData& data : kPaymentRequestData) {
    if (basic_card_issuer_network == data.basic_card_issuer_network) {
      return data.issuer_network;
    }
  }
  return kGenericPaymentRequestData.issuer_network;
}

std::string GetBasicCardIssuerNetworkForNumber(std::u16string_view card_number,
                                               bool empty_if_invalid) {
  if (empty_if_invalid && !IsValidCreditCardNumber(card_number)) {
    return "";
  }
  return GetPaymentRequestData(GetCardNetwork(card_number)).basic_card_issuer_network;
}

}

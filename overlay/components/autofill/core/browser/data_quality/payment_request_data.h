#ifndef COMPONENTS_AUTOFILL_CORE_BROWSER_DATA_QUALITY_PAYMENT_REQUEST_DATA_H_
#define COMPONENTS_AUTOFILL_CORE_BROWSER_DATA_QUALITY_PAYMENT_REQUEST_DATA_H_

#include <string>
#include <string_view>

namespace autofill::data_util {

// Used to map Chrome card issuer networks to Payment Request API basic card
// payment spec issuer networks and icons.
// https://w3c.github.io/webpayments-methods-card/#method-id
struct PaymentRequestData {
  const char* issuer_network;
  const char* basic_card_issuer_network;
  const int icon_resource_id;
  const int a11y_label_resource_id;
};

// Returns the Payment Request API basic card payment spec data for the provided
// autofill credit card `network`.  Will set the network and the icon to
// "generic" for any unrecognized type.
const PaymentRequestData& GetPaymentRequestData(
    std::string_view issuer_network);

// Returns the autofill credit card issuer network string for the provided
// Payment Request API basic card payment spec `basic_card_card_issuer_network`.
const char* GetIssuerNetworkForBasicCardIssuerNetwork(
    std::string_view basic_card_issuer_network);

std::string GetBasicCardIssuerNetworkForNumber(std::u16string_view card_number,
                                               bool empty_if_invalid);

}

#endif

#include <memory>
#include <optional>
#include <string>
#include <utility>

#include "base/check.h"
#include "base/base_paths_android.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/i18n/icubridge/default_icu_locale.h"
#include "base/location.h"
#include "base/memory/ref_counted.h"
#include "base/memory/raw_ptr.h"
#include "base/no_destructor.h"
#include "base/path_service.h"
#include "base/task/sequenced_task_runner.h"
#include "base/time/time.h"
#include "chrome/browser/android/httpclient/public_asset_fetcher.h"
#include "components/autofill/core/browser/data_quality/addresses/address_normalizer_impl.h"
#include "components/autofill/core/browser/geo/subkey_requester.h"
#include "components/prefs/json_pref_store.h"
#include "net/base/net_errors.h"
#include "net/traffic_annotation/network_traffic_annotation.h"
#include "third_party/libaddressinput/chromium/chrome_storage_impl.h"
#include "third_party/libaddressinput/src/cpp/include/libaddressinput/source.h"
#include "third_party/libaddressinput/src/cpp/include/libaddressinput/storage.h"
#include "url/gurl.h"

#include "chrome/browser/autofill/android/address_rules_factory_jni/AddressNormalizerFactory_jni.h"
#include "chrome/browser/autofill/android/address_rules_factory_jni/SubKeyRequesterFactory_jni.h"

namespace autofill {
namespace {

constexpr size_t kMaxAddressMetadataBytes = 8 * 1024 * 1024;

bool IsAddressMetadataUrl(const GURL& url) {
  return url.SchemeIs("https") &&
         url.host() == "chromium-i18n.appspot.com" &&
         url.EffectiveIntPort() == 443 &&
         url.path().starts_with("/ssl-aggregate-address/") &&
         !url.has_username() && !url.has_password() && !url.has_query() &&
         !url.has_ref();
}

class AddressMetadataRequest
    : public base::RefCounted<AddressMetadataRequest> {
 public:
  using Callback = ::i18n::addressinput::Source::Callback;

  AddressMetadataRequest(std::string key, const Callback& callback)
      : key_(std::move(key)), callback_(&callback) {}

  void Start(const GURL& url) {
    if (!IsAddressMetadataUrl(url)) {
      Complete(false, std::nullopt);
      return;
    }

    auto annotation = net::DefineNetworkTrafficAnnotation(
        "vium_address_metadata", R"(
          semantics {
            sender: "Address Format Metadata"
            description: "Downloads postal address validation rules."
            trigger: "The user edits an address or a shipping address."
            data: "Address metadata region keys without user identifiers."
            destination: GOOGLE_OWNED_SERVICE
          }
          policy {
            cookies_allowed: NO
            setting: "This request occurs when editing postal addresses."
            policy_exception_justification: "Public address format data."
          })");

    base::SequencedTaskRunner::GetCurrentDefault()->PostDelayedTask(
        FROM_HERE,
        base::BindOnce(&AddressMetadataRequest::Timeout, base::WrapRefCounted(this)),
        base::Seconds(5));
    vium::FetchPublicAsset(
        url, base::BindRepeating(&IsAddressMetadataUrl), annotation,
        kMaxAddressMetadataBytes,
        base::BindOnce(&AddressMetadataRequest::OnResponse,
                       base::WrapRefCounted(this)),
        true);
  }

 private:
  friend class base::RefCounted<AddressMetadataRequest>;
  ~AddressMetadataRequest() = default;

  void Timeout() { Complete(false, std::nullopt); }

  void OnResponse(vium::PublicAssetResponse response) {
    if (response.net_error == net::OK && response.http_status >= 200 &&
        response.http_status < 300) {
      Complete(true, std::move(response.body));
    } else {
      Complete(false, std::nullopt);
    }
  }

  void Complete(bool success, std::optional<std::string> data) {
    const Callback* callback = callback_.get();
    if (!callback) {
      return;
    }
    callback_ = nullptr;
    (*callback)(success, key_, std::move(data));
  }

  const std::string key_;
  raw_ptr<const Callback> callback_;
};

class LocalAddressMetadataSource final : public ::i18n::addressinput::Source {
 public:
  void Get(const std::string& key, const Callback& downloaded) const override {
    auto request = base::MakeRefCounted<AddressMetadataRequest>(key, downloaded);
    request->Start(GURL(std::string(I18N_ADDRESS_VALIDATION_DATA_URL) + key));
  }
};

std::unique_ptr<::i18n::addressinput::Storage> CreateAddressRulesStorage() {
  static base::NoDestructor<scoped_refptr<JsonPrefStore>> store([] {
    base::FilePath directory;
    CHECK(base::PathService::Get(base::DIR_ANDROID_APP_DATA, &directory));
    auto prefs = base::MakeRefCounted<JsonPrefStore>(
        directory.AppendASCII("Address Validation Rules"));
    prefs->ReadPrefsAsync(nullptr);
    return prefs;
  }());
  return std::make_unique<ChromeStorageImpl>(store->get());
}

}

static jni_zero::ScopedJavaLocalRef<jobject>
JNI_AddressNormalizerFactory_GetInstance(JNIEnv* env) {
  static base::NoDestructor<AddressNormalizerImpl> normalizer(
      std::make_unique<LocalAddressMetadataSource>(), CreateAddressRulesStorage(),
      base::i18n::GetDefaultIcuLocale());
  return normalizer->GetJavaObject();
}

static jni_zero::ScopedJavaLocalRef<jobject>
JNI_SubKeyRequesterFactory_GetInstance(JNIEnv* env) {
  static base::NoDestructor<SubKeyRequester> requester(
      std::make_unique<LocalAddressMetadataSource>(), CreateAddressRulesStorage(),
      base::i18n::GetDefaultIcuLocale().language_subtag());
  return requester->GetJavaObject();
}

}

DEFINE_JNI(AddressNormalizerFactory)
DEFINE_JNI(SubKeyRequesterFactory)

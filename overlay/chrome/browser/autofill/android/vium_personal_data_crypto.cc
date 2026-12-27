#include "chrome/browser/autofill/android/vium_personal_data_crypto.h"

#include <stdint.h>

#include <utility>
#include <vector>

#include "base/android/jni_android.h"
#include "base/android/jni_array.h"
#include "base/android/jni_string.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/task/thread_pool.h"
#include "base/types/expected.h"
#include "chrome/browser/autofill/android/personal_data_key_jni/PersonalDataEncryptionKey_jni.h"
#include "components/os_crypt/async/browser/key_provider.h"
#include "components/os_crypt/async/browser/os_crypt_async.h"
#include "components/os_crypt/async/common/algorithm.mojom.h"
#include "components/os_crypt/async/common/encryptor.h"
#include "crypto/secure_util.h"

namespace vium {
namespace {

constexpr char kPersonalDataKeyTag[] = "vium1";
constexpr char kPasswordDataKeyTag[] = "vium2";

class PersonalDataKeyProvider final : public os_crypt_async::KeyProvider {
 public:
  PersonalDataKeyProvider(const base::FilePath& directory, bool for_passwords)
      : directory_(directory), for_passwords_(for_passwords) {}

  void GetKey(KeyCallback callback) override {
    base::ThreadPool::PostTaskAndReplyWithResult(
        FROM_HERE, {base::MayBlock(), base::TaskPriority::USER_VISIBLE},
        base::BindOnce(
            [](const base::FilePath& path, bool for_passwords) {
              return Java_PersonalDataEncryptionKey_loadOrCreateKey(
                  base::android::AttachCurrentThread(), path.value(),
                  for_passwords);
            },
            directory_, for_passwords_),
        base::BindOnce(
            [](const char* tag, KeyCallback callback,
               std::vector<uint8_t> bytes) {
              using Key = os_crypt_async::Encryptor::Key;
              if (bytes.size() != Key::kAES256GCMKeySize) {
                crypto::SecureZeroBuffer(bytes);
                std::move(callback).Run(
                    tag, base::unexpected(KeyError::kTemporarilyUnavailable));
                return;
              }
              Key key(bytes, os_crypt_async::mojom::Algorithm::kAES256GCM);
              crypto::SecureZeroBuffer(bytes);
              std::move(callback).Run(tag, std::move(key));
            },
            for_passwords_ ? kPasswordDataKeyTag : kPersonalDataKeyTag,
            std::move(callback)));
  }

  bool UseForEncryption() override { return true; }

 private:
  const base::FilePath directory_;
  const bool for_passwords_;
};

std::unique_ptr<os_crypt_async::OSCryptAsync> CreateCrypt(
    const base::FilePath& directory,
    bool for_passwords) {
  using OSCryptAsync = os_crypt_async::OSCryptAsync;
  std::vector<std::pair<OSCryptAsync::Precedence,
                        std::unique_ptr<os_crypt_async::KeyProvider>>>
      providers;
  providers.emplace_back(
      10, std::make_unique<PersonalDataKeyProvider>(directory, for_passwords));
  return std::make_unique<OSCryptAsync>(std::move(providers));
}

}  // namespace

std::unique_ptr<os_crypt_async::OSCryptAsync> CreateLocalPersonalDataCrypt(
    const base::FilePath& directory) {
  return CreateCrypt(directory, false);
}

std::unique_ptr<os_crypt_async::OSCryptAsync> CreateLocalPasswordDataCrypt(
    const base::FilePath& directory) {
  return CreateCrypt(directory, true);
}

}  // namespace vium

DEFINE_JNI(PersonalDataEncryptionKey)

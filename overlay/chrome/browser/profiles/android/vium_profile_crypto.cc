#include "chrome/browser/profiles/android/vium_profile_crypto.h"

#include <memory>
#include <utility>
#include <vector>

#include "base/functional/callback.h"
#include "base/no_destructor.h"
#include "components/os_crypt/async/browser/os_crypt_async.h"
#include "components/os_crypt/async/browser/posix_key_provider.h"
#include "components/os_crypt/async/common/encryptor.h"

namespace vium {

void GetLocalProfileEncryptor(
    base::OnceCallback<void(scoped_refptr<os_crypt_async::Encryptor>)> callback) {
  static base::NoDestructor<os_crypt_async::OSCryptAsync> os_crypt([] {
    std::vector<std::pair<os_crypt_async::OSCryptAsync::Precedence,
                          std::unique_ptr<os_crypt_async::KeyProvider>>>
        providers;
    providers.emplace_back(5, std::make_unique<os_crypt_async::PosixKeyProvider>());
    return providers;
  }());
  os_crypt->GetInstance(std::move(callback));
}

}

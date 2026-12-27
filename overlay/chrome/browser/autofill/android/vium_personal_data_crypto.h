#ifndef CHROME_BROWSER_AUTOFILL_ANDROID_VIUM_PERSONAL_DATA_CRYPTO_H_
#define CHROME_BROWSER_AUTOFILL_ANDROID_VIUM_PERSONAL_DATA_CRYPTO_H_

#include <memory>

namespace base {
class FilePath;
}

namespace os_crypt_async {
class OSCryptAsync;
}

namespace vium {

std::unique_ptr<os_crypt_async::OSCryptAsync> CreateLocalPersonalDataCrypt(
    const base::FilePath& directory);
std::unique_ptr<os_crypt_async::OSCryptAsync> CreateLocalPasswordDataCrypt(
    const base::FilePath& directory);

}  // namespace vium

#endif

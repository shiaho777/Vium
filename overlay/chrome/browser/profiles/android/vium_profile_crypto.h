#ifndef CHROME_BROWSER_PROFILES_ANDROID_VIUM_PROFILE_CRYPTO_H_
#define CHROME_BROWSER_PROFILES_ANDROID_VIUM_PROFILE_CRYPTO_H_

#include "base/functional/callback_forward.h"
#include "base/memory/scoped_refptr.h"

namespace os_crypt_async {
class Encryptor;
}

namespace vium {
void GetLocalProfileEncryptor(
    base::OnceCallback<void(scoped_refptr<os_crypt_async::Encryptor>)> callback);
}

#endif

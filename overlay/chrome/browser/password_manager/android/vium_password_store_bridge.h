#ifndef CHROME_BROWSER_PASSWORD_MANAGER_ANDROID_VIUM_PASSWORD_STORE_BRIDGE_H_
#define CHROME_BROWSER_PASSWORD_MANAGER_ANDROID_VIUM_PASSWORD_STORE_BRIDGE_H_

#include "base/functional/callback_forward.h"
#include "base/time/time.h"

namespace base {
class FilePath;
}

namespace vium {

void ClearLocalPasswords(const base::FilePath& directory,
                         base::Time begin,
                         base::Time end,
                         base::OnceCallback<void(bool)> callback);

}

#endif

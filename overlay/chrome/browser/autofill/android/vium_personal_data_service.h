#ifndef CHROME_BROWSER_AUTOFILL_ANDROID_VIUM_PERSONAL_DATA_SERVICE_H_
#define CHROME_BROWSER_AUTOFILL_ANDROID_VIUM_PERSONAL_DATA_SERVICE_H_

#include <string>

#include "base/android/scoped_java_ref.h"
#include "base/functional/callback_forward.h"
#include "base/time/time.h"

namespace base {
class FilePath;
}

namespace autofill {
class EntityDataManager;
class PersonalDataManager;
}

namespace vium {

autofill::PersonalDataManager& GetLocalPersonalDataManager(
    const base::FilePath& directory,
    const base::android::JavaRef<jobject>& java_image_fetcher);

autofill::EntityDataManager& GetLocalEntityDataManager(
    const base::FilePath& directory,
    const base::android::JavaRef<jobject>& java_image_fetcher);

void GetLocalPersonalDataSummary(
    const base::FilePath& directory,
    const base::android::JavaRef<jobject>& java_image_fetcher,
    base::Time begin,
    base::Time end,
    base::OnceCallback<void(std::u16string)> done);

void ClearLocalPersonalData(
    const base::FilePath& directory,
    const base::android::JavaRef<jobject>& java_image_fetcher,
    base::Time begin,
    base::Time end,
    base::OnceCallback<void(bool)> done);

}

#endif

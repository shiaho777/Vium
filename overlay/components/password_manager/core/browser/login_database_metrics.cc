#include "components/password_manager/core/browser/login_database_metrics.h"

#include "base/metrics/histogram_functions.h"

namespace password_manager::metrics_util {

void LogDeleteUndecryptableLoginsReturnValue(
    DeleteCorruptedPasswordsResult result) {
  base::UmaHistogramEnumeration(
      "PasswordManager.DeleteUndecryptableLoginsReturnValue", result);
}

}  // namespace password_manager::metrics_util

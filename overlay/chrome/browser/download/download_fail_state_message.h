#ifndef CHROME_BROWSER_DOWNLOAD_DOWNLOAD_FAIL_STATE_MESSAGE_H_
#define CHROME_BROWSER_DOWNLOAD_DOWNLOAD_FAIL_STATE_MESSAGE_H_

#include <string>

#include "components/download/public/common/download_interrupt_reasons.h"
#include "components/offline_items_collection/core/fail_state.h"

namespace download {

std::u16string GetFailStateMessage(offline_items_collection::FailState fail_state);
DownloadInterruptReason GetInterruptReason(offline_items_collection::FailState fail_state);

}

#endif

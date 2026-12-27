#ifndef CHROME_BROWSER_HISTORY_ANDROID_VIUM_PROFILE_HISTORY_H_
#define CHROME_BROWSER_HISTORY_ANDROID_VIUM_PROFILE_HISTORY_H_

namespace base {
class FilePath;
}

namespace favicon {
class FaviconService;
}

namespace history {
class HistoryService;
}

namespace vium {
history::HistoryService* GetLocalHistoryService(
    const base::FilePath& directory);
history::HistoryService* FindLocalHistoryService(
    const base::FilePath& directory);
favicon::FaviconService* GetLocalFaviconService(
    const base::FilePath& directory);
}

#endif

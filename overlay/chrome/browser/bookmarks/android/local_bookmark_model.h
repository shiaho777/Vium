#ifndef CHROME_BROWSER_BOOKMARKS_ANDROID_LOCAL_BOOKMARK_MODEL_H_
#define CHROME_BROWSER_BOOKMARKS_ANDROID_LOCAL_BOOKMARK_MODEL_H_

namespace base {
class FilePath;
}

namespace bookmarks {
class BookmarkModel;
}

namespace vium {
bookmarks::BookmarkModel* GetLocalBookmarkModel(const base::FilePath& directory);
}

#endif

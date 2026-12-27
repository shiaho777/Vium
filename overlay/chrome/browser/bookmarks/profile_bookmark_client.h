#ifndef CHROME_BROWSER_BOOKMARKS_PROFILE_BOOKMARK_CLIENT_H_
#define CHROME_BROWSER_BOOKMARKS_PROFILE_BOOKMARK_CLIENT_H_

#include <memory>
#include <string>

#include "base/functional/callback.h"
#include "base/memory/raw_ptr.h"
#include "components/power_bookmarks/core/bookmark_client_base.h"

class BookmarkUndoService;
class PrefService;

namespace bookmarks {
class ManagedBookmarkService;
}

namespace favicon {
class FaviconService;
}

namespace history {
class HistoryService;
}

namespace signin {
class PersistentRepeatingTimer;
}

namespace sync_bookmarks {
class BookmarkSyncService;
}

class ProfileBookmarkClient : public power_bookmarks::BookmarkClientBase {
 public:
  using FaviconServiceGetter =
      base::RepeatingCallback<favicon::FaviconService*()>;
  using HistoryServiceGetter =
      base::RepeatingCallback<history::HistoryService*()>;

  ProfileBookmarkClient(
      PrefService* prefs,
      bookmarks::ManagedBookmarkService* managed_bookmark_service,
      sync_bookmarks::BookmarkSyncService* local_bookmark_sync_service,
      sync_bookmarks::BookmarkSyncService* account_bookmark_sync_service,
      BookmarkUndoService* bookmark_undo_service,
      FaviconServiceGetter favicon_service_getter,
      HistoryServiceGetter history_service_getter);
  ~ProfileBookmarkClient() override;

  void Init(bookmarks::BookmarkModel* model) override;
  base::CancelableTaskTracker::TaskId GetFaviconImageForPageURL(
      const GURL& page_url,
      favicon_base::FaviconImageCallback callback,
      base::CancelableTaskTracker* tracker) override;
  bool SupportsTypedCountForUrls() override;
  void GetTypedCountForUrls(UrlTypedCountMap* url_typed_count_map) override;
  bookmarks::LoadManagedNodeCallback GetLoadManagedNodeCallback() override;
  bool IsSyncFeatureEnabledIncludingBookmarks() override;
  bool CanSetPermanentNodeTitle(
      const bookmarks::BookmarkNode* permanent_node) override;
  bool IsNodeManaged(const bookmarks::BookmarkNode* node) override;
  bookmarks::BookmarkFormFactor GetBookmarkFormFactor() override;
  std::string EncodeLocalOrSyncableBookmarkSyncMetadata() override;
  std::string EncodeAccountBookmarkSyncMetadata() override;
  void DecodeLocalOrSyncableBookmarkSyncMetadata(
      const std::string& metadata_str,
      const base::RepeatingClosure& schedule_save_closure) override;
  DecodeAccountBookmarkSyncMetadataResult DecodeAccountBookmarkSyncMetadata(
      const std::string& metadata_str,
      const base::RepeatingClosure& schedule_save_closure) override;
  void OnBookmarkNodeRemovedUndoable(
      const bookmarks::BookmarkNode* parent,
      size_t index,
      std::unique_ptr<bookmarks::BookmarkNode> node) override;
  void SchedulePersistentTimerForDailyMetrics(
      base::RepeatingClosure metrics_callback) override;
  void GetEncryptor(base::OnceCallback<
                    void(scoped_refptr<os_crypt_async::Encryptor>)>) override = 0;

 private:
  const raw_ptr<PrefService> prefs_;
  const raw_ptr<bookmarks::ManagedBookmarkService> managed_bookmark_service_;
  const raw_ptr<sync_bookmarks::BookmarkSyncService> local_bookmark_sync_service_;
  const raw_ptr<sync_bookmarks::BookmarkSyncService> account_bookmark_sync_service_;
  const raw_ptr<BookmarkUndoService> bookmark_undo_service_;
  const FaviconServiceGetter favicon_service_getter_;
  const HistoryServiceGetter history_service_getter_;
  raw_ptr<bookmarks::BookmarkModel> model_ = nullptr;
  std::unique_ptr<signin::PersistentRepeatingTimer> repeating_timer_;
};

#endif

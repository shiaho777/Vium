#include "chrome/browser/bookmarks/profile_bookmark_client.h"

#include <utility>

#include "base/check.h"
#include "base/metrics/histogram_functions.h"
#include "base/time/time.h"
#include "build/build_config.h"
#include "components/bookmarks/browser/bookmark_node.h"
#include "components/bookmarks/common/bookmark_pref_names.h"
#include "components/bookmarks/managed/managed_bookmark_service.h"
#include "components/favicon/core/favicon_util.h"
#include "components/favicon_base/favicon_types.h"
#include "components/history/core/browser/history_service.h"
#include "components/history/core/browser/url_database.h"
#include "components/prefs/pref_service.h"
#include "components/signin/public/base/persistent_repeating_timer.h"
#include "components/sync_bookmarks/bookmark_model_view.h"
#include "components/sync_bookmarks/bookmark_sync_service.h"
#include "components/undo/bookmark_undo_service.h"

#if BUILDFLAG(IS_ANDROID)
#include "base/android/device_info.h"
#endif

ProfileBookmarkClient::ProfileBookmarkClient(
    PrefService* prefs,
    bookmarks::ManagedBookmarkService* managed_bookmark_service,
    sync_bookmarks::BookmarkSyncService* local_bookmark_sync_service,
    sync_bookmarks::BookmarkSyncService* account_bookmark_sync_service,
    BookmarkUndoService* bookmark_undo_service,
    FaviconServiceGetter favicon_service_getter,
    HistoryServiceGetter history_service_getter)
    : prefs_(prefs),
      managed_bookmark_service_(managed_bookmark_service),
      local_bookmark_sync_service_(local_bookmark_sync_service),
      account_bookmark_sync_service_(account_bookmark_sync_service),
      bookmark_undo_service_(bookmark_undo_service),
      favicon_service_getter_(std::move(favicon_service_getter)),
      history_service_getter_(std::move(history_service_getter)) {
  CHECK(prefs_);
  base::UmaHistogramBoolean(
      "Bookmarks.BookmarkBar.Shown",
      prefs_->GetBoolean(bookmarks::prefs::kShowBookmarkBar));
}

ProfileBookmarkClient::~ProfileBookmarkClient() = default;

void ProfileBookmarkClient::Init(bookmarks::BookmarkModel* model) {
  BookmarkClientBase::Init(model);
  if (managed_bookmark_service_) {
    managed_bookmark_service_->BookmarkModelCreated(model);
  }
  model_ = model;
}

base::CancelableTaskTracker::TaskId
ProfileBookmarkClient::GetFaviconImageForPageURL(
    const GURL& page_url,
    favicon_base::FaviconImageCallback callback,
    base::CancelableTaskTracker* tracker) {
  return favicon::GetFaviconImageForPageURL(
      favicon_service_getter_.Run(), page_url, favicon_base::IconType::kFavicon,
      std::move(callback), tracker);
}

bool ProfileBookmarkClient::SupportsTypedCountForUrls() {
  return true;
}

void ProfileBookmarkClient::GetTypedCountForUrls(
    UrlTypedCountMap* url_typed_count_map) {
  auto* history_service = history_service_getter_.Run();
  history::URLDatabase* url_db =
      history_service ? history_service->InMemoryDatabase() : nullptr;
  if (!url_db) {
    return;
  }

  for (auto& url_typed_count_pair : *url_typed_count_map) {
    history::URLRow url_row;
    const GURL* url = url_typed_count_pair.first;
    if (url && url_db->GetRowForURL(*url, &url_row)) {
      url_typed_count_pair.second = url_row.typed_count();
    }
  }
}

bookmarks::LoadManagedNodeCallback
ProfileBookmarkClient::GetLoadManagedNodeCallback() {
  if (!managed_bookmark_service_) {
    return bookmarks::LoadManagedNodeCallback();
  }

  return managed_bookmark_service_->GetLoadManagedNodeCallback();
}

bool ProfileBookmarkClient::IsSyncFeatureEnabledIncludingBookmarks() {
  return local_bookmark_sync_service_->IsTrackingMetadata();
}

bool ProfileBookmarkClient::CanSetPermanentNodeTitle(
    const bookmarks::BookmarkNode* permanent_node) {
  return !managed_bookmark_service_ ||
         managed_bookmark_service_->CanSetPermanentNodeTitle(permanent_node);
}

bool ProfileBookmarkClient::IsNodeManaged(const bookmarks::BookmarkNode* node) {
  return managed_bookmark_service_ &&
         managed_bookmark_service_->IsNodeManaged(node);
}

bookmarks::BookmarkFormFactor ProfileBookmarkClient::GetBookmarkFormFactor() {
#if BUILDFLAG(IS_ANDROID)
  return base::android::device_info::is_desktop()
             ? bookmarks::BookmarkFormFactor::kDesktop
             : bookmarks::BookmarkFormFactor::kMobile;
#else
  return bookmarks::BookmarkFormFactor::kDesktop;
#endif
}

std::string ProfileBookmarkClient::EncodeLocalOrSyncableBookmarkSyncMetadata() {
  return local_bookmark_sync_service_->EncodeBookmarkSyncMetadata();
}

std::string ProfileBookmarkClient::EncodeAccountBookmarkSyncMetadata() {
  if (!account_bookmark_sync_service_) {
    return std::string();
  }

  return account_bookmark_sync_service_->EncodeBookmarkSyncMetadata();
}

void ProfileBookmarkClient::DecodeLocalOrSyncableBookmarkSyncMetadata(
    const std::string& metadata_str,
    const base::RepeatingClosure& schedule_save_closure) {
  local_bookmark_sync_service_->DecodeBookmarkSyncMetadata(
      metadata_str, schedule_save_closure,
      std::make_unique<
          sync_bookmarks::BookmarkModelViewUsingLocalOrSyncableNodes>(model_));
}

ProfileBookmarkClient::DecodeAccountBookmarkSyncMetadataResult
ProfileBookmarkClient::DecodeAccountBookmarkSyncMetadata(
    const std::string& metadata_str,
    const base::RepeatingClosure& schedule_save_closure) {
  if (!account_bookmark_sync_service_) {
    return DecodeAccountBookmarkSyncMetadataResult::
        kMustRemoveAccountPermanentFolders;
  }

  account_bookmark_sync_service_->DecodeBookmarkSyncMetadata(
      metadata_str, schedule_save_closure,
      std::make_unique<sync_bookmarks::BookmarkModelViewUsingAccountNodes>(
          model_));
  return account_bookmark_sync_service_->IsTrackingMetadata()
             ? DecodeAccountBookmarkSyncMetadataResult::kSuccess
             : DecodeAccountBookmarkSyncMetadataResult::
                   kMustRemoveAccountPermanentFolders;
}

void ProfileBookmarkClient::OnBookmarkNodeRemovedUndoable(
    const bookmarks::BookmarkNode* parent,
    size_t index,
    std::unique_ptr<bookmarks::BookmarkNode> node) {
  bookmark_undo_service_->AddUndoEntryForRemovedNode(parent, index,
                                                     std::move(node));
}

void ProfileBookmarkClient::SchedulePersistentTimerForDailyMetrics(
    base::RepeatingClosure metrics_callback) {
  repeating_timer_ = std::make_unique<signin::PersistentRepeatingTimer>(
      prefs_, bookmarks::prefs::kBookmarkStorageComputationLastUpdatePref,
      base::Hours(24), std::move(metrics_callback));
  repeating_timer_->Start();
}

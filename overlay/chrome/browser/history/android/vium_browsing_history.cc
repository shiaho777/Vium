#include <cstdint>
#include <map>
#include <memory>
#include <optional>
#include <string>
#include <utility>
#include <vector>

#include "base/android/callback_android.h"
#include "base/android/jni_android.h"
#include "base/android/jni_string.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/location.h"
#include "base/memory/raw_ref.h"
#include "base/memory/weak_ptr.h"
#include "base/task/cancelable_task_tracker.h"
#include "components/history/core/browser/history_service.h"
#include "base/strings/utf_string_conversions.h"
#include "base/task/sequenced_task_runner.h"
#include "base/time/time.h"
#include "chrome/browser/history/android/vium_profile_history.h"
#include "components/history/core/browser/browsing_history_driver.h"
#include "components/history/core/browser/browsing_history_service.h"
#include "components/history/core/browser/history_types.h"
#include "components/history/core/browser/time_period_filter_utils.h"
#include "components/url_formatter/url_formatter.h"
#include "third_party/jni_zero/default_conversions.h"
#include "url/android/gurl_android.h"
#include "url/gurl.h"

namespace jni_zero {

template <>
inline std::vector<int64_t> FromJniType<std::vector<int64_t>>(
    JNIEnv* env,
    const JavaRef<jobject>& value) {
  return FromJniArray<std::vector<int64_t>>(env, value);
}

template <>
inline ScopedJavaLocalRef<jobject> ToJniType<std::vector<int64_t>>(
    JNIEnv* env,
    const std::vector<int64_t>& value) {
  return ScopedJavaLocalRef<jobject>(ToJniArray(env, value));
}

}

#include "chrome/browser/history/android/local_history_jni/ViumBrowsingHistory_jni.h"

namespace vium {
namespace {

using history::BrowsingHistoryService;
using jni_zero::JavaRef;

base::Time FromJavaTime(int64_t time_ms) {
  return time_ms == 0 ? base::Time()
                      : base::Time::FromMillisecondsSinceUnixEpoch(time_ms);
}

int64_t ToJavaTime(base::Time time) {
  return time.is_null() ? 0 : time.InMillisecondsSinceUnixEpoch();
}

class LocalBrowsingHistory final : public history::BrowsingHistoryDriver {
 public:
  LocalBrowsingHistory(const JavaRef<jobject>& peer,
                       history::HistoryService& history)
      : history_(history),
        peer_(peer),
        service_(this, &history, nullptr, nullptr, nullptr, nullptr) {}

  void Query(const JavaRef<jobject>& entries,
             const std::u16string& query,
             history::QueryOptions options) {
    result_.Reset(entries);
    continuation_.Reset();
    service_.QueryHistory(query, options);
  }

  void ContinueQuery(const JavaRef<jobject>& entries) {
    if (continuation_) {
      result_.Reset(entries);
      std::move(continuation_).Run();
    }
  }

  void QueryApps() { service_.GetAllAppIds(); }

  void GetLastVisit(const std::string& host, const JavaRef<jobject>& callback) {
    service_.GetLastVisitToHostBeforeRecentNavigations(
        host, base::BindOnce(&base::android::RunTimeCallbackAndroid,
                             jni_zero::ScopedJavaGlobalRef<jobject>(callback)));
  }

  void MarkItemForRemoval(
      const GURL& url,
      const std::optional<std::string>& app_id,
      const std::map<GURL, std::vector<int64_t>>& timestamps) {
    BrowsingHistoryService::HistoryEntry entry;
    entry.url = url;
    entry.app_id = app_id;
    for (const auto& [visited_url, visits] : timestamps) {
      for (int64_t visit : visits) {
        entry.all_timestamps[visited_url].insert(
            base::Time::FromDeltaSinceWindowsEpoch(base::Microseconds(visit)));
      }
    }
    pending_removals_.push_back(std::move(entry));
  }

  void RemoveItems(bool allowed, bool archive) {
    if (archive && allowed) {
      std::vector<history::ExpireHistoryArgs> ranges;
      for (const auto& entry : std::exchange(pending_removals_, {})) {
        for (const auto& [url, visits] : entry.all_timestamps) {
          for (base::Time time : visits) {
            auto& range = ranges.emplace_back();
            range.urls.insert(url);
            range.begin_time = time;
            range.end_time = time + base::Microseconds(1);
          }
        }
      }
      history_->ExpireHistory(
          ranges, base::BindOnce(&LocalBrowsingHistory::OnRemoveVisitsComplete,
                                 weak_factory_.GetWeakPtr()),
          &deletions_);
      return;
    }
    allow_deletions_ = allowed;
    service_.RemoveVisits(std::exchange(pending_removals_, {}));
  }

  void OnQueryComplete(
      const std::vector<BrowsingHistoryService::HistoryEntry>& entries,
      const BrowsingHistoryService::QueryResultsInfo& info,
      base::OnceClosure continuation) override {
    auto result = std::move(result_);
    continuation_ = std::move(continuation);
    JNIEnv* env = base::android::AttachCurrentThread();
    for (const auto& entry : entries) {
      std::u16string domain = url_formatter::IDNToUnicode(entry.url.GetHost());
      if (domain.empty()) {
        domain = base::UTF8ToUTF16(entry.url.GetScheme() + ":");
      }
      std::vector<GURL> urls;
      std::vector<std::vector<int64_t>> timestamps;
      for (const auto& [url, visits] : entry.all_timestamps) {
        urls.push_back(url);
        auto& visit_times = timestamps.emplace_back();
        for (base::Time visit : visits) {
          visit_times.push_back(
              visit.ToDeltaSinceWindowsEpoch().InMicroseconds());
        }
      }
      Java_ViumBrowsingHistory_addEntry(
          env, result, entry.url, domain, entry.title, entry.app_id,
          ToJavaTime(entry.time), urls, timestamps, entry.blocked_visit,
          entry.is_actor_visit);
    }
    Java_ViumBrowsingHistory_onQueryComplete(env, peer_, result,
                                             !info.reached_beginning);
  }

  void OnGetAllAppIds(const std::vector<std::string>& app_ids) override {
    Java_ViumBrowsingHistory_onQueryAppsComplete(
        base::android::AttachCurrentThread(), peer_, app_ids);
  }

  void OnRemoveVisitsComplete() override { NotifyRemoveComplete(true); }

  void OnRemoveVisitsFailed() override { NotifyRemoveComplete(false); }

  void HistoryDeleted() override {
    Java_ViumBrowsingHistory_onHistoryDeleted(
        base::android::AttachCurrentThread(), peer_);
  }

  void HasOtherFormsOfBrowsingHistory(bool available, bool) override {
    Java_ViumBrowsingHistory_onOtherFormsOfHistory(
        base::android::AttachCurrentThread(), peer_, available);
  }

  void OnRemoveVisits(const std::vector<history::ExpireHistoryArgs>&) override {
  }

  bool AllowHistoryDeletions() override { return allow_deletions_; }

  bool ShouldHideWebHistoryUrl(const GURL&) override { return false; }

  void ShouldShowNoticeAboutOtherFormsOfBrowsingHistory(
      const syncer::SyncService*,
      history::WebHistoryService*,
      base::OnceCallback<void(bool)> callback) override {
    std::move(callback).Run(false);
  }

 private:
  void NotifyRemoveComplete(bool succeeded) {
    Java_ViumBrowsingHistory_onRemoveComplete(
        base::android::AttachCurrentThread(), peer_, succeeded);
  }

  const raw_ref<history::HistoryService> history_;
  base::CancelableTaskTracker deletions_;
  jni_zero::ScopedJavaGlobalRef<jobject> peer_;
  jni_zero::ScopedJavaGlobalRef<jobject> result_;
  base::OnceClosure continuation_;
  std::vector<BrowsingHistoryService::HistoryEntry> pending_removals_;
  bool allow_deletions_ = false;
  BrowsingHistoryService service_;
  base::WeakPtrFactory<LocalBrowsingHistory> weak_factory_{this};
};

LocalBrowsingHistory& SessionFromHandle(int64_t handle) {
  return *reinterpret_cast<LocalBrowsingHistory*>(handle);
}

}

static int64_t JNI_ViumBrowsingHistory_Create(const JavaRef<jobject>& peer,
                                              const std::string& directory) {
  auto* history = GetLocalHistoryService(base::FilePath(directory));
  if (!history) {
    return 0;
  }
  return reinterpret_cast<intptr_t>(new LocalBrowsingHistory(peer, *history));
}

static void JNI_ViumBrowsingHistory_Destroy(int64_t session_handle) {
  base::SequencedTaskRunner::GetCurrentDefault()->DeleteSoon(
      FROM_HERE, &SessionFromHandle(session_handle));
}

static void JNI_ViumBrowsingHistory_QueryHistory(
    int64_t session_handle,
    const JavaRef<jobject>& entries,
    const std::u16string& query,
    const std::optional<std::string>& app_id,
    const std::optional<std::string>& hostname,
    const std::vector<std::string>& client_ids,
    bool include_user_visits,
    bool include_actor_visits,
    int64_t begin_time_ms,
    int64_t end_time_ms,
    bool archive) {
  history::QueryOptions options;
  options.max_count = 150;
  options.policy_for_404_visits = history::VisitQuery404sPolicy::kExclude404s;
  options.duplicate_policy = archive ? history::QueryOptions::KEEP_ALL_DUPLICATES
                                     : history::QueryOptions::REMOVE_DUPLICATES_PER_DAY;
  options.include_user_visits = include_user_visits;
  options.include_actor_visits = include_actor_visits;
  options.app_id = app_id;
  if (hostname) {
    options.hostname_suffix = *hostname;
  }
  options.client_ids = client_ids;
  options.begin_time = FromJavaTime(begin_time_ms);
  options.end_time = FromJavaTime(end_time_ms);
  SessionFromHandle(session_handle).Query(entries, query, std::move(options));
}

static void JNI_ViumBrowsingHistory_QueryHistoryContinuation(
    int64_t session_handle,
    const JavaRef<jobject>& entries) {
  SessionFromHandle(session_handle).ContinueQuery(entries);
}

static void JNI_ViumBrowsingHistory_QueryApps(int64_t session_handle) {
  SessionFromHandle(session_handle).QueryApps();
}

static void JNI_ViumBrowsingHistory_CollectTimePeriods(
    JNIEnv* env,
    const JavaRef<jobject>& periods) {
  for (const auto& period :
       history::ComputeTimePeriodOptions(base::Time::Now())) {
    Java_ViumBrowsingHistory_addTimePeriod(
        env, periods, static_cast<int>(period.id), period.label,
        ToJavaTime(period.begin_time), ToJavaTime(period.end_time));
  }
}

static void JNI_ViumBrowsingHistory_GetLastVisit(
    int64_t session_handle,
    const std::string& host,
    const JavaRef<jobject>& callback) {
  SessionFromHandle(session_handle).GetLastVisit(host, callback);
}

static void JNI_ViumBrowsingHistory_MarkItemForRemoval(
    int64_t session_handle,
    const GURL& url,
    const std::optional<std::string>& app_id,
    const std::map<GURL, std::vector<int64_t>>& timestamps) {
  SessionFromHandle(session_handle).MarkItemForRemoval(url, app_id, timestamps);
}

static void JNI_ViumBrowsingHistory_RemoveItems(int64_t session_handle,
                                                bool allowed, bool archive) {
  SessionFromHandle(session_handle).RemoveItems(allowed, archive);
}

}

DEFINE_JNI(ViumBrowsingHistory)

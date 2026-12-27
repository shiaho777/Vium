#include "chrome/browser/history/android/vium_profile_history.h"

#include <cstdint>
#include <map>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

#include "base/android/callback_android.h"
#include "base/android/jni_string.h"
#include "base/check.h"
#include "base/check_op.h"
#include "base/files/file_path.h"
#include "base/files/file_util.h"
#include "base/functional/bind.h"
#include "base/location.h"
#include "base/logging.h"
#include "base/memory/ref_counted_memory.h"
#include "base/no_destructor.h"
#include "base/numerics/safe_conversions.h"
#include "base/scoped_observation.h"
#include "base/sequence_checker.h"
#include "base/strings/utf_string_conversions.h"
#include "base/task/cancelable_task_tracker.h"
#include "base/task/sequenced_task_runner.h"
#include "base/time/time.h"
#include "chrome/browser/history/history_utils.h"
#include "components/browsing_data/core/history_counter_text.h"
#include "components/browsing_data/core/time_period.h"
#include "components/download/public/common/download_interrupt_reasons.h"
#include "components/favicon/core/favicon_client.h"
#include "components/favicon/core/favicon_service_impl.h"
#include "components/favicon_base/favicon_types.h"
#include "components/history/core/browser/history_backend_client.h"
#include "components/history/core/browser/history_client.h"
#include "components/history/core/browser/history_database_params.h"
#include "components/history/core/browser/history_service.h"
#include "components/history/core/browser/history_service_observer.h"
#include "components/history/core/browser/history_types.h"
#include "components/history/core/browser/visit_delegate.h"
#include "components/version_info/channel.h"
#include "third_party/skia/include/core/SkBitmap.h"
#include "third_party/jni_zero/default_conversions.h"
#include "ui/base/page_transition_types.h"
#include "ui/gfx/android/java_bitmap.h"
#include "ui/gfx/codec/png_codec.h"
#include "url/android/gurl_android.h"
#include "url/gurl.h"

#include "chrome/browser/history/android/local_history_jni/ViumProfileHistory_jni.h"

namespace vium {
namespace {

using HistorySummaryCallback = base::OnceCallback<void(std::u16string)>;

browsing_data::TimePeriod ToDeletionTimePeriod(int32_t time_period) {
  CHECK_GE(time_period, 0);
  CHECK_LE(time_period,
           static_cast<int>(browsing_data::TimePeriod::TIME_PERIOD_LAST));
  return static_cast<browsing_data::TimePeriod>(time_period);
}

class LocalHistoryClient final : public history::HistoryClient {
 public:
  void OnHistoryServiceCreated(history::HistoryService*) override {}
  bool CanDeferBackendInit() const override { return false; }
  void Shutdown() override {}
  history::CanAddURLCallback GetThreadSafeCanAddURLCallback() const override {
    return base::BindRepeating(&CanAddURLToHistory);
  }
  void NotifyProfileError(sql::InitStatus status, const std::string&) override {
    LOG(ERROR) << "History database initialization failed: "
               << static_cast<int>(status);
  }
  std::unique_ptr<history::HistoryBackendClient> CreateBackendClient()
      override {
    return nullptr;
  }
  void UpdateBookmarkLastUsedTime(int64_t, base::Time) override {}
};

class LocalHistoryDeletionObserver final
    : public history::HistoryServiceObserver {
 public:
  LocalHistoryDeletionObserver(history::HistoryService& service,
                               const jni_zero::JavaRef<jobject>& peer)
      : peer_(peer) {
    observation_.Observe(&service);
  }

  void Stop() {
    observation_.Reset();
    base::SequencedTaskRunner::GetCurrentDefault()->DeleteSoon(FROM_HERE, this);
  }

  void OnHistoryDeletions(history::HistoryService* service,
                          const history::DeletionInfo& deletion) override {
    std::vector<std::string> urls;
    urls.reserve(deletion.deleted_rows().size());
    for (const auto& row : deletion.deleted_rows()) {
      if (!row.url().is_empty() && row.url().is_valid()) {
        urls.push_back(row.url().spec());
      }
    }
    Java_ViumProfileHistory_notifyHistoryDeleted(
        jni_zero::AttachCurrentThread(), peer_, urls,
        deletion.time_range().IsValid(), deletion.time_range().IsAllTime());
  }

  void HistoryServiceBeingDeleted(history::HistoryService* service) override {
    observation_.Reset();
  }

 private:
  jni_zero::ScopedJavaGlobalRef<jobject> peer_;
  base::ScopedObservation<history::HistoryService,
                          history::HistoryServiceObserver>
      observation_{this};
};

class LocalHistoryState {
 public:
  history::HistoryService* GetOrCreate(const base::FilePath& directory) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    CHECK(directory.IsAbsolute() && !directory.ReferencesParent());
    if (auto existing = profiles_.find(directory);
        existing != profiles_.end()) {
      return existing->second.history.get();
    }
    if (!base::CreateDirectory(directory)) {
      LOG(ERROR) << "Unable to create history profile directory";
      return nullptr;
    }
    auto service = std::make_unique<history::HistoryService>(
        std::make_unique<LocalHistoryClient>(), nullptr, nullptr, nullptr);
    service->Init(history::HistoryDatabaseParams(
        directory, download::DOWNLOAD_INTERRUPT_REASON_NONE,
        download::DOWNLOAD_INTERRUPT_REASON_CRASH,
        version_info::Channel::UNKNOWN));
    auto& profile = profiles_.try_emplace(directory).first->second;
    profile.history = std::move(service);
    return profile.history.get();
  }

  history::HistoryService* Find(const base::FilePath& directory) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    auto existing = profiles_.find(directory);
    return existing == profiles_.end() ? nullptr : existing->second.history.get();
  }

  favicon::FaviconService* GetFaviconService(const base::FilePath& directory) {
    auto* history = GetOrCreate(directory);
    if (!history) {
      return nullptr;
    }
    auto& profile = profiles_.at(directory);
    if (!profile.favicon) {
      profile.favicon = std::make_unique<favicon::FaviconServiceImpl>(nullptr, history);
    }
    return profile.favicon.get();
  }

  void GetPageTitle(const base::FilePath& directory,
                    const GURL& url,
                    base::OnceCallback<void(const std::string&)> callback) {
    if (auto* service = GetOrCreate(directory)) {
      service->QueryURL(
          url,
          base::BindOnce(
              [](base::OnceCallback<void(const std::string&)> callback,
                 history::QueryURLResult result) {
                std::move(callback).Run(
                    result.success ? base::UTF16ToUTF8(result.row.title())
                                   : std::string());
              },
              std::move(callback)),
          &tasks_);
      return;
    }
    std::move(callback).Run(std::string());
  }

  void ClearHistory(const base::FilePath& directory,
                    browsing_data::TimePeriod time_period,
                    base::OnceClosure on_complete) {
    if (auto* service = GetOrCreate(directory)) {
      service->DeleteLocalAndRemoteHistoryBetween(
          nullptr, browsing_data::CalculateBeginDeleteTime(time_period),
          browsing_data::CalculateEndDeleteTime(time_period), std::nullopt,
          std::move(on_complete), &tasks_);
      return;
    }
    std::move(on_complete).Run();
  }

  void GetVisitedDomains(
      const base::FilePath& directory,
      browsing_data::TimePeriod time_period,
      history::HistoryService::GetUniqueDomainsVisitedCallback callback) {
    auto* service = GetOrCreate(directory);
    if (!service) {
      std::move(callback).Run(history::DomainsVisitedResult());
      return;
    }
    service->GetUniqueDomainsVisited(
        browsing_data::CalculateBeginDeleteTime(time_period),
        browsing_data::CalculateEndDeleteTime(time_period),
        history::VisitQuery404sPolicy::kInclude404s,
        std::move(callback), &tasks_);
  }

 private:
  struct ProfileServices {
    std::unique_ptr<history::HistoryService> history;
    std::unique_ptr<favicon::FaviconService> favicon;
  };

  SEQUENCE_CHECKER(sequence_checker_);
  std::map<base::FilePath, ProfileServices> profiles_;
  base::CancelableTaskTracker tasks_;
};

LocalHistoryState& GetHistoryState() {
  static base::NoDestructor<LocalHistoryState> state;
  return *state;
}

}

history::HistoryService* GetLocalHistoryService(
    const base::FilePath& directory) {
  return GetHistoryState().GetOrCreate(directory);
}

history::HistoryService* FindLocalHistoryService(
    const base::FilePath& directory) {
  return GetHistoryState().Find(directory);
}

favicon::FaviconService* GetLocalFaviconService(const base::FilePath& directory) {
  return GetHistoryState().GetFaviconService(directory);
}

static bool JNI_ViumProfileHistory_RecordVisit(
    const std::string& directory,
    const GURL& url,
    std::optional<std::u16string> title,
    std::optional<std::string> app_id,
    bool forward_or_back,
    int64_t visit_time_us) {
  if (!CanAddURLToHistory(url)) {
    return false;
  }
  auto* service = GetHistoryState().GetOrCreate(base::FilePath(directory));
  if (!service) {
    return false;
  }
  history::HistoryAddPageArgs visit;
  visit.url = url;
  visit.time = visit_time_us == 0
                   ? base::Time::Now()
                   : base::Time::FromDeltaSinceWindowsEpoch(
                         base::Microseconds(visit_time_us));
  visit.top_level_url = url;
  visit.frame_url = url;
  visit.title = std::move(title);
  visit.app_id = std::move(app_id);
  if (forward_or_back) {
    visit.transition = ui::PageTransitionFromInt(
        ui::PAGE_TRANSITION_LINK | ui::PAGE_TRANSITION_FORWARD_BACK);
  }
  service->AddPage(std::move(visit));
  return true;
}

static void JNI_ViumProfileHistory_SetPageTitle(const std::string& directory,
                                                const GURL& url,
                                                const std::u16string& title) {
  if (auto* service = GetHistoryState().Find(base::FilePath(directory))) {
    service->SetPageTitle(url, title);
  }
}

static void JNI_ViumProfileHistory_SetPageFavicon(
    const std::string& directory,
    const GURL& url,
    const jni_zero::JavaRef<jobject>& favicon) {
  if (!url.SchemeIsHTTPOrHTTPS() || !favicon) {
    return;
  }
  const base::FilePath profile_directory(directory);
  if (!GetHistoryState().Find(profile_directory)) {
    return;
  }
  SkBitmap bitmap;
  {
    gfx::JavaBitmap java_bitmap(favicon);
    if (java_bitmap.format() != gfx::BITMAP_FORMAT_ARGB_8888 ||
        java_bitmap.size().IsEmpty()) {
      return;
    }
    bitmap = gfx::CreateSkBitmapFromJavaBitmap(java_bitmap);
  }
  if (bitmap.isNull()) {
    return;
  }
  auto png = gfx::PNGCodec::EncodeBGRASkBitmap(bitmap, false);
  if (png) {
    GetLocalFaviconService(profile_directory)
        ->MergeFavicon(
            url, url, favicon_base::IconType::kFavicon,
            base::MakeRefCounted<base::RefCountedBytes>(std::move(*png)),
            gfx::Size(bitmap.width(), bitmap.height()));
  }
}

static void JNI_ViumProfileHistory_GetPageTitleForUrl(
    const std::string& directory,
    const GURL& url,
    const jni_zero::JavaRef<jobject>& java_callback) {
  auto callback = base::BindOnce(
      &base::android::RunStringCallbackAndroid,
      base::android::ScopedJavaGlobalRef<jobject>(java_callback));
  if (!CanAddURLToHistory(url)) {
    std::move(callback).Run(std::string());
    return;
  }
  GetHistoryState().GetPageTitle(base::FilePath(directory), url,
                                 std::move(callback));
}

static int64_t JNI_ViumProfileHistory_ObserveDeletions(
    const std::string& directory,
    const jni_zero::JavaRef<jobject>& observer) {
  auto* service = GetLocalHistoryService(base::FilePath(directory));
  return service ? reinterpret_cast<intptr_t>(
                       new LocalHistoryDeletionObserver(*service, observer))
                 : 0;
}

static void JNI_ViumProfileHistory_StopObservingDeletions(
    int64_t observation_handle) {
  if (observation_handle) {
    reinterpret_cast<LocalHistoryDeletionObserver*>(observation_handle)->Stop();
  }
}

static void JNI_ViumProfileHistory_ClearHistory(const std::string& directory,
                                                int32_t time_period,
                                                base::OnceClosure on_complete) {
  GetHistoryState().ClearHistory(
      base::FilePath(directory), ToDeletionTimePeriod(time_period),
      std::move(on_complete));
}

static void JNI_ViumProfileHistory_GetHistorySummary(
    const std::string& directory,
    int32_t time_period,
    HistorySummaryCallback callback) {
  GetHistoryState().GetVisitedDomains(
      base::FilePath(directory), ToDeletionTimePeriod(time_period),
      base::BindOnce(
          [](HistorySummaryCallback callback,
             history::DomainsVisitedResult result) {
            const auto& domains = result.all_visited_domains;
            std::string_view most_recent_domain =
                domains.empty() ? std::string_view() : domains.front();
            std::move(callback).Run(browsing_data::FormatHistoryCounterText(
                domains.size(), most_recent_domain, false));
          },
          std::move(callback)));
}

static void JNI_ViumProfileHistory_GetDomainVisits(
    const std::string& directory,
    int32_t time_period,
    const jni_zero::JavaRef<jobject>& callback) {
  GetHistoryState().GetVisitedDomains(
      base::FilePath(directory), ToDeletionTimePeriod(time_period),
      base::BindOnce(
          [](jni_zero::ScopedJavaGlobalRef<jobject> callback,
             history::DomainsVisitedResult result) {
            const auto& domains = result.all_visited_domains;
            std::u16string most_recent_domain =
                domains.empty() ? std::u16string()
                                : base::UTF8ToUTF16(domains.front());
            base::android::RunObjectCallbackAndroid(
                callback,
                Java_ViumProfileHistory_createDomainVisits(
                    jni_zero::AttachCurrentThread(), most_recent_domain,
                    base::checked_cast<int32_t>(domains.size())));
          },
          jni_zero::ScopedJavaGlobalRef<jobject>(callback)));
}

}

DEFINE_JNI(ViumProfileHistory)

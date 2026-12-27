#include "chrome/browser/android/ntp/most_visited_sites_bridge.h"

#include <map>
#include <memory>
#include <utility>

#include "base/android/jni_android.h"
#include "base/android/jni_string.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/memory/ref_counted.h"
#include "base/no_destructor.h"
#include "base/scoped_observation.h"
#include "base/sequence_checker.h"
#include "chrome/browser/history/android/vium_profile_history.h"
#include "chrome/browser/history/history_utils.h"
#include "chrome/browser/profiles/android/vium_profile_preferences.h"
#include "chrome/browser/search_engines/android/vium_profile_search_services.h"
#include "components/favicon/android/large_icon_bridge.h"
#include "components/history/core/browser/history_constants.h"
#include "components/history/core/browser/history_service.h"
#include "components/history/core/browser/history_service_observer.h"
#include "components/history/core/browser/top_sites_impl.h"
#include "components/image_fetcher/core/image_fetcher.h"
#include "components/ntp_tiles/constants.h"
#include "components/ntp_tiles/custom_links_manager_impl.h"
#include "components/ntp_tiles/icon_cacher_impl.h"
#include "components/ntp_tiles/most_visited_sites.h"
#include "services/data_decoder/public/cpp/data_decoder.h"

#include "chrome/browser/ui/android/favicon/profile_jni_headers/FaviconProfile_jni.h"

namespace {

class LocalTopSitesEntry final : public history::HistoryServiceObserver {
 public:
  LocalTopSitesEntry(const base::FilePath& directory,
                     PrefService& prefs,
                     history::HistoryService& history)
      : sites_(base::MakeRefCounted<history::TopSitesImpl>(
            &prefs,
            &history,
            &vium::GetLocalTemplateUrlService(directory),
            history::PrepopulatedPageList(),
            base::BindRepeating(&CanAddURLToHistory))) {
    sites_->Init(directory.Append(history::kTopSitesFilename));
    history_observation_.Observe(&history);
  }

  scoped_refptr<history::TopSites> sites() const { return sites_; }

  void OnURLVisited(history::HistoryService* service,
                    const history::VisitedURLInfo& visit) override {
    sites_->OnNavigationCommitted(visit.url_row.url());
  }

  void HistoryServiceBeingDeleted(history::HistoryService* service) override {
    history_observation_.Reset();
    sites_->ShutdownOnUIThread();
  }

 private:
  const scoped_refptr<history::TopSitesImpl> sites_;
  base::ScopedObservation<history::HistoryService,
                          history::HistoryServiceObserver>
      history_observation_{this};
};

class LocalTopSites {
 public:
  scoped_refptr<history::TopSites> Get(const base::FilePath& directory,
                                       PrefService& prefs,
                                       history::HistoryService& history) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    auto [entry, inserted] = sites_.try_emplace(directory);
    if (inserted) {
      entry->second =
          std::make_unique<LocalTopSitesEntry>(directory, prefs, history);
    }
    return entry->second->sites();
  }

 private:
  SEQUENCE_CHECKER(sequence_checker_);
  std::map<base::FilePath, std::unique_ptr<LocalTopSitesEntry>> sites_;
};

}

MostVisitedSitesProfileServices GetMostVisitedSitesProfileServices(
    const base::android::JavaRef<jobject>& java_profile) {
  auto* env = base::android::AttachCurrentThread();
  if (!java_profile || Java_FaviconProfile_isOffTheRecord(env, java_profile)) {
    return {};
  }
  auto java_directory = Java_FaviconProfile_getDirectory(env, java_profile);
  if (!java_directory) {
    return {};
  }
  const base::FilePath directory(
      base::android::ConvertJavaStringToUTF8(env, java_directory));
  auto* history = vium::GetLocalHistoryService(directory);
  auto* favicon_service = vium::GetLocalFaviconService(directory);
  auto* large_icon_service =
      favicon::GetLargeIconServiceForJavaContext(java_profile);
  if (!history || !favicon_service || !large_icon_service) {
    return {};
  }

  auto& prefs = vium::GetLocalProfilePreferences(directory);
  static base::NoDestructor<LocalTopSites> top_sites;
  auto custom_links = std::make_unique<ntp_tiles::CustomLinksManagerImpl>(
      ntp_tiles::CustomLinksManagerImpl::Options{
          .prefs = &prefs,
          .history_service = history,
          .max_links = ntp_tiles::kMaxNumCustomLinks,
          .scope = ntp_tiles::CustomLinksScope::kMobile});
  auto icon_cacher = std::make_unique<ntp_tiles::IconCacherImpl>(
      favicon_service, large_icon_service, nullptr, nullptr);
  return {
      std::make_unique<ntp_tiles::MostVisitedSites>(
          &prefs, nullptr, top_sites->Get(directory, prefs, *history), nullptr,
          std::move(custom_links), nullptr, std::move(icon_cacher), false),
      base::BindRepeating(&vium::FindLocalHistoryService, directory),
  };
}

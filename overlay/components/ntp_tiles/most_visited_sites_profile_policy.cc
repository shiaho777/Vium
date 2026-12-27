#include "components/ntp_tiles/most_visited_sites.h"

#include <memory>
#include <utility>

#include "base/functional/callback.h"
#include "components/ntp_tiles/icon_cacher.h"
#include "components/supervised_user/core/common/buildflags.h"

#if BUILDFLAG(ENABLE_SUPERVISED_USERS)
#include "base/memory/raw_ptr.h"
#include "base/scoped_observation.h"
#include "components/signin/public/identity_manager/tribool.h"
#include "components/supervised_user/core/browser/family_link_user_capabilities.h"
#include "components/supervised_user/core/browser/supervised_user_url_filtering_service.h"
#endif

namespace ntp_tiles {
namespace {

class BrowserProfilePolicy final
    : public MostVisitedSites::ProfilePolicy
#if BUILDFLAG(ENABLE_SUPERVISED_USERS)
    ,
      public supervised_user::SupervisedUserUrlFilteringService::Observer
#endif
{
 public:
  BrowserProfilePolicy(
      signin::IdentityManager* identity_manager,
      supervised_user::SupervisedUserService* supervised_user_service,
      supervised_user::SupervisedUserUrlFilteringService* filtering_service)
      : has_allowlist_(supervised_user_service != nullptr)
#if BUILDFLAG(ENABLE_SUPERVISED_USERS)
        ,
        identity_manager_(identity_manager)
#endif
  {
#if BUILDFLAG(ENABLE_SUPERVISED_USERS)
    if (filtering_service) {
      filtering_observation_.Observe(filtering_service);
    }
#endif
  }

  bool HasAllowlist() const override { return has_allowlist_; }

  bool IsUrlBlocked(const GURL& url) const override {
#if BUILDFLAG(ENABLE_SUPERVISED_USERS)
    auto* service = filtering_observation_.GetSource();
    return service && service->GetFilteringBehavior(url).IsBlocked();
#else
    return false;
#endif
  }

  bool AllowsPopularSites() const override {
#if BUILDFLAG(ENABLE_SUPERVISED_USERS)
    return !identity_manager_ ||
           supervised_user::IsPrimaryAccountSubjectToParentalControls(
               identity_manager_) != signin::Tribool::kTrue;
#else
    return true;
#endif
  }

  void SetOnFilteringChanged(base::RepeatingClosure callback) override {
#if BUILDFLAG(ENABLE_SUPERVISED_USERS)
    on_filtering_changed_ = std::move(callback);
#endif
  }

#if BUILDFLAG(ENABLE_SUPERVISED_USERS)
  void OnUrlFilteringServiceChanged() override {
    if (on_filtering_changed_) {
      on_filtering_changed_.Run();
    }
  }
#endif

 private:
  const bool has_allowlist_;
#if BUILDFLAG(ENABLE_SUPERVISED_USERS)
  const raw_ptr<signin::IdentityManager> identity_manager_;
  base::RepeatingClosure on_filtering_changed_;
  base::ScopedObservation<
      supervised_user::SupervisedUserUrlFilteringService,
      supervised_user::SupervisedUserUrlFilteringService::Observer>
      filtering_observation_{this};
#endif
};

}

MostVisitedSites::MostVisitedSites(
    PrefService* prefs,
    signin::IdentityManager* identity_manager,
    supervised_user::SupervisedUserService* supervised_user_service,
    supervised_user::SupervisedUserUrlFilteringService* filtering_service,
    scoped_refptr<history::TopSites> top_sites,
    std::unique_ptr<PopularSites> popular_sites,
    std::unique_ptr<CustomLinksManager> custom_links,
    std::unique_ptr<EnterpriseShortcutsManager> enterprise_shortcuts,
    std::unique_ptr<IconCacher> icon_cacher,
    bool is_default_chrome_app_migrated)
    : MostVisitedSites(
          prefs,
          std::make_unique<BrowserProfilePolicy>(identity_manager,
                                                 supervised_user_service,
                                                 filtering_service),
          std::move(top_sites),
          std::move(popular_sites),
          std::move(custom_links),
          std::move(enterprise_shortcuts),
          std::move(icon_cacher),
          is_default_chrome_app_migrated) {}

}

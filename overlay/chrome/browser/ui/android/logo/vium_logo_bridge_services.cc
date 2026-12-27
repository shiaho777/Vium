#include "chrome/browser/ui/android/logo/logo_bridge.h"

#include <map>
#include <memory>
#include <utility>

#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/functional/callback_helpers.h"
#include "base/no_destructor.h"
#include "base/sequence_checker.h"
#include "chrome/browser/android/httpclient/public_asset_fetcher.h"
#include "chrome/browser/image_fetcher/bounded_bitmap_decoder.h"
#include "chrome/browser/search_engines/android/vium_profile_search_services.h"
#include "components/search_provider_logos/logo_service_impl.h"
#include "net/base/net_errors.h"
#include "net/http/http_status_code.h"
#include "services/network/public/cpp/shared_url_loader_factory.h"
#include "url/gurl.h"

namespace {

constexpr int kMaxLogoDimension = 4096;

void FetchLogo(const GURL& url,
               net::NetworkTrafficAnnotationTag traffic_annotation,
               size_t max_body_bytes,
               search_provider_logos::LogoServiceImpl::FetchCallback callback) {
  vium::FetchPublicAsset(
      url, {}, traffic_annotation, max_body_bytes,
      base::BindOnce(
          [](search_provider_logos::LogoServiceImpl::FetchCallback callback,
             vium::PublicAssetResponse response) {
            const bool succeeded = response.net_error == net::OK &&
                                   response.http_status == net::HTTP_OK;
            std::move(callback).Run(succeeded, false, std::move(response.body));
          },
          std::move(callback)));
}

void SendLocalDoodleImpression(
    const GURL& url,
    net::NetworkTrafficAnnotationTag traffic_annotation) {
  vium::FetchPublicAsset(url, base::BindRepeating([](const GURL& url) {
                           return url.SchemeIs("https");
                         }),
                         traffic_annotation, 0, base::DoNothing());
}

class LocalLogoServices {
 public:
  search_provider_logos::LogoService* Get(const base::FilePath& directory) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    if (!directory.IsAbsolute() || directory.ReferencesParent()) {
      return nullptr;
    }

    auto [entry, inserted] = services_.try_emplace(directory);
    if (inserted) {
      entry->second = std::make_unique<search_provider_logos::LogoServiceImpl>(
          directory.AppendASCII("Search Logos"), nullptr,
          &vium::GetLocalTemplateUrlService(directory),
          std::make_unique<vium::BoundedBitmapDecoder>(kMaxLogoDimension),
          nullptr, base::BindRepeating([] { return false; }),
          base::BindRepeating(&FetchLogo));
    }
    return entry->second.get();
  }

 private:
  SEQUENCE_CHECKER(sequence_checker_);
  std::map<base::FilePath, std::unique_ptr<search_provider_logos::LogoService>>
      services_;
};

}

LogoBridge::Services LogoBridge::GetServices(
    const jni_zero::JavaRef<jobject>&,
    const std::optional<std::string>& local_directory) {
  if (!local_directory) {
    return {};
  }
  static base::NoDestructor<LocalLogoServices> services;
  auto* logo_service = services->Get(base::FilePath(*local_directory));
  if (!logo_service) {
    return {};
  }
  return {logo_service, base::BindRepeating(&SendLocalDoodleImpression)};
}

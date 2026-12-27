#include "chrome/browser/ui/android/logo/logo_bridge.h"

#include <memory>
#include <utility>

#include "base/check.h"
#include "base/functional/bind.h"
#include "base/memory/scoped_refptr.h"
#include "chrome/browser/profiles/profile.h"
#include "chrome/browser/search_provider_logos/logo_service_factory.h"
#include "net/http/http_response_headers.h"
#include "services/network/public/cpp/resource_request.h"
#include "services/network/public/cpp/shared_url_loader_factory.h"
#include "services/network/public/cpp/simple_url_loader.h"
#include "url/gurl.h"

namespace {

void SendChromiumDoodleImpression(
    const scoped_refptr<network::SharedURLLoaderFactory>& url_loader_factory,
    const GURL& url,
    net::NetworkTrafficAnnotationTag traffic_annotation) {
  auto request = std::make_unique<network::ResourceRequest>();
  request->url = url;
  auto loader =
      network::SimpleURLLoader::Create(std::move(request), traffic_annotation);
  loader->SetRetryOptions(0, network::SimpleURLLoader::RETRY_NEVER);

  auto* loader_ptr = loader.get();
  loader_ptr->DownloadHeadersOnly(
      url_loader_factory.get(),
      base::BindOnce([](std::unique_ptr<network::SimpleURLLoader>,
                        scoped_refptr<net::HttpResponseHeaders>) {},
                     std::move(loader)));
}

}

LogoBridge::Services LogoBridge::GetServices(
    const jni_zero::JavaRef<jobject>& profile,
    const std::optional<std::string>&) {
  Profile* native_profile = Profile::FromJavaObject(profile);
  CHECK(native_profile, base::NotFatalUntil::M162);
  return {LogoServiceFactory::GetForProfile(native_profile),
          base::BindRepeating(&SendChromiumDoodleImpression,
                              native_profile->GetURLLoaderFactory())};
}

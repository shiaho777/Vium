#ifndef CHROME_BROWSER_ANDROID_HTTPCLIENT_PUBLIC_ASSET_FETCHER_H_
#define CHROME_BROWSER_ANDROID_HTTPCLIENT_PUBLIC_ASSET_FETCHER_H_

#include <cstddef>
#include <string>

#include "base/functional/callback_forward.h"
#include "net/traffic_annotation/network_traffic_annotation.h"

class GURL;

namespace vium {

struct PublicAssetResponse {
  int net_error = 0;
  int http_status = 0;
  std::string body;
  std::string mime_type;
  std::string content_location;
};

using PublicAssetUrlPolicy = base::RepeatingCallback<bool(const GURL&)>;
using PublicAssetCallback = base::OnceCallback<void(PublicAssetResponse)>;

void FetchPublicAsset(const GURL& url,
                      PublicAssetUrlPolicy url_policy,
                      net::NetworkTrafficAnnotationTag traffic_annotation,
                      size_t max_body_bytes,
                      PublicAssetCallback callback,
                      bool require_public_endpoint = false);

}

#endif

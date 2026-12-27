#include "chrome/browser/android/httpclient/public_asset_fetcher.h"

#include <memory>
#include <optional>
#include <utility>

#include "base/check.h"
#include "base/functional/bind.h"
#include "base/location.h"
#include "base/memory/ref_counted.h"
#include "base/memory/scoped_refptr.h"
#include "base/message_loop/message_pump_type.h"
#include "base/no_destructor.h"
#include "base/task/bind_post_task.h"
#include "base/task/single_thread_task_runner.h"
#include "base/threading/thread.h"
#include "base/time/time.h"
#include "base/timer/timer.h"
#include "net/base/io_buffer.h"
#include "net/base/isolation_info.h"
#include "net/base/net_errors.h"
#include "net/base/network_handle.h"
#include "net/base/transport_info.h"
#include "net/http/http_response_headers.h"
#include "net/http/http_status_code.h"
#include "net/proxy_resolution/proxy_config_service_android.h"
#include "net/url_request/redirect_info.h"
#include "net/url_request/url_request.h"
#include "net/url_request/url_request_context.h"
#include "net/url_request/url_request_context_builder.h"
#include "url/gurl.h"

namespace vium {
namespace {

bool IsRequestAllowed(const PublicAssetUrlPolicy& policy, const GURL& url) {
  return url.is_valid() && url.SchemeIsHTTPOrHTTPS() && !url.has_username() &&
         !url.has_password() && (!policy || policy.Run(url));
}

class AssetRequest final : public base::RefCounted<AssetRequest>,
                           public net::URLRequest::Delegate {
 public:
  AssetRequest(net::URLRequestContext& context,
               const GURL& url,
               PublicAssetUrlPolicy url_policy,
               net::NetworkTrafficAnnotationTag traffic_annotation,
               size_t max_body_bytes,
               PublicAssetCallback callback,
               bool require_public_endpoint)
      : request_(context.CreateRequest(url,
                                       net::DEFAULT_PRIORITY,
                                       this,
                                       traffic_annotation,
                                       net::handles::kInvalidNetworkHandle)),
        url_policy_(std::move(url_policy)),
        max_body_bytes_(max_body_bytes),
        require_public_endpoint_(require_public_endpoint),
        callback_(std::move(callback)) {}

  void Start() {
    request_->set_isolation_info(
        net::IsolationInfo::CreateTransient(std::nullopt));
    request_->set_disallow_credentials();
    timeout_.Start(
        FROM_HERE, base::Seconds(30),
        base::BindOnce(&AssetRequest::Finish, base::WrapRefCounted(this),
                       net::ERR_TIMED_OUT));
    request_->Start();
  }

 private:
  friend class base::RefCounted<AssetRequest>;
  ~AssetRequest() override = default;

  int OnConnected(net::URLRequest*,
                  const net::TransportInfo& info,
                  net::CompletionOnceCallback) override {
    if (require_public_endpoint_ &&
        (info.type != net::TransportType::kDirect ||
         !info.endpoint.address().IsPubliclyRoutable())) {
      return net::ERR_BLOCKED_BY_LOCAL_NETWORK_ACCESS_CHECKS;
    }
    return net::OK;
  }

  void OnReceivedRedirect(net::URLRequest* request,
                          const net::RedirectInfo& redirect,
                          bool* defer_redirect) override {
    if (!IsRequestAllowed(url_policy_, redirect.new_url) ||
        (request->url().SchemeIs("https") &&
         !redirect.new_url.SchemeIs("https"))) {
      *defer_redirect = true;
      Finish(net::ERR_UNSAFE_REDIRECT);
    }
  }

  void OnResponseStarted(net::URLRequest* request, int error) override {
    if (error != net::OK || !request->response_headers()) {
      Finish(error == net::OK ? net::ERR_INVALID_RESPONSE : error);
      return;
    }
    auto* headers = request->response_headers();
    response_.http_status = headers->response_code();
    request->GetMimeType(&response_.mime_type);
    headers->EnumerateHeader(nullptr, "content-location",
                             &response_.content_location);
    if (response_.http_status != net::HTTP_OK || max_body_bytes_ == 0) {
      Finish(net::OK);
      return;
    }
    Read(request->Read(buffer_.get(), buffer_->size()));
  }

  void OnReadCompleted(net::URLRequest*, int bytes_read) override {
    Read(bytes_read);
  }

  void Read(int bytes_read) {
    while (bytes_read > 0) {
      if (static_cast<size_t>(bytes_read) >
          max_body_bytes_ - response_.body.size()) {
        Finish(net::ERR_FILE_TOO_BIG);
        return;
      }
      response_.body.append(buffer_->data(), bytes_read);
      bytes_read = request_->Read(buffer_.get(), buffer_->size());
    }
    if (bytes_read != net::ERR_IO_PENDING) {
      Finish(bytes_read);
    }
  }

  void Finish(int error) {
    const auto keep_alive = base::WrapRefCounted(this);
    if (!callback_) {
      return;
    }
    auto callback = std::move(callback_);
    timeout_.Stop();
    request_.reset();
    response_.net_error = error;
    if (error != net::OK) {
      response_.body.clear();
      response_.http_status = 0;
    }
    std::move(callback).Run(std::move(response_));
  }

  std::unique_ptr<net::URLRequest> request_;
  PublicAssetUrlPolicy url_policy_;
  const size_t max_body_bytes_;
  const bool require_public_endpoint_;
  PublicAssetCallback callback_;
  const scoped_refptr<net::IOBufferWithSize> buffer_ =
      base::MakeRefCounted<net::IOBufferWithSize>(4096);
  PublicAssetResponse response_;
  base::OneShotTimer timeout_;
};

class PublicAssetNetwork {
 public:
  PublicAssetNetwork() {
    CHECK(thread_.StartWithOptions(
        base::Thread::Options(base::MessagePumpType::IO, 0)));
    auto proxy_config_service = std::make_unique<net::ProxyConfigServiceAndroid>(
        thread_.task_runner(), base::SingleThreadTaskRunner::GetCurrentDefault());
    proxy_config_service->set_exclude_pac_url(true);
    thread_.task_runner()->PostTask(
        FROM_HERE,
        base::BindOnce(&PublicAssetNetwork::InitializeContext,
                       base::Unretained(this), std::move(proxy_config_service)));
  }

  void Download(const GURL& url,
                PublicAssetUrlPolicy url_policy,
                net::NetworkTrafficAnnotationTag traffic_annotation,
                size_t max_body_bytes,
                PublicAssetCallback callback,
                bool require_public_endpoint) {
    thread_.task_runner()->PostTask(
        FROM_HERE,
        base::BindOnce(&PublicAssetNetwork::StartDownload,
                       base::Unretained(this), url, std::move(url_policy),
                       traffic_annotation, max_body_bytes, std::move(callback),
                       require_public_endpoint));
  }

 private:
  void InitializeContext(
      std::unique_ptr<net::ProxyConfigService> proxy_config_service) {
    net::URLRequestContextBuilder builder;
    builder.DisableHttpCache();
    builder.set_proxy_config_service(std::move(proxy_config_service));
    context_ = builder.Build();
  }

  void StartDownload(const GURL& url,
                     PublicAssetUrlPolicy url_policy,
                     net::NetworkTrafficAnnotationTag traffic_annotation,
                     size_t max_body_bytes,
                     PublicAssetCallback callback,
                     bool require_public_endpoint) {
    if (!IsRequestAllowed(url_policy, url)) {
      PublicAssetResponse response;
      response.net_error = net::ERR_INVALID_URL;
      std::move(callback).Run(std::move(response));
      return;
    }
    CHECK(context_);
    base::MakeRefCounted<AssetRequest>(
        *context_, url, std::move(url_policy), traffic_annotation,
        max_body_bytes, std::move(callback), require_public_endpoint)
        ->Start();
  }

  base::Thread thread_{"PublicAssetNetwork"};
  std::unique_ptr<net::URLRequestContext> context_;
};

void SchedulePublicAssetDownload(
    const GURL& url,
    PublicAssetUrlPolicy url_policy,
    net::NetworkTrafficAnnotationTag traffic_annotation,
    size_t max_body_bytes,
    PublicAssetCallback callback,
    bool require_public_endpoint) {
  static base::NoDestructor<PublicAssetNetwork> network;
  network->Download(url, std::move(url_policy), traffic_annotation,
                    max_body_bytes, std::move(callback),
                    require_public_endpoint);
}

}

void FetchPublicAsset(const GURL& url,
                      PublicAssetUrlPolicy url_policy,
                      net::NetworkTrafficAnnotationTag traffic_annotation,
                      size_t max_body_bytes,
                      PublicAssetCallback callback,
                      bool require_public_endpoint) {
  base::SingleThreadTaskRunner::GetMainThreadDefault()->PostTask(
      FROM_HERE,
      base::BindOnce(&SchedulePublicAssetDownload, url, std::move(url_policy),
                     traffic_annotation, max_body_bytes,
                     base::BindPostTaskToCurrentDefault(std::move(callback)),
                     require_public_endpoint));
}

}

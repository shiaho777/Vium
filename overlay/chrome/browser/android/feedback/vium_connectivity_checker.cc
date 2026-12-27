#include <stdint.h>

#include <memory>
#include <string>
#include <utility>

#include "base/android/jni_android.h"
#include "base/android/jni_string.h"
#include "base/android/scoped_java_ref.h"
#include "base/functional/bind.h"
#include "base/no_destructor.h"
#include "base/task/bind_post_task.h"
#include "base/task/single_thread_task_runner.h"
#include "base/threading/thread.h"
#include "base/time/time.h"
#include "base/timer/timer.h"
#include "chrome/android/app_utility_jni/ConnectivityChecker_jni.h"
#include "chrome/browser/android/feedback/connectivity_check_result.h"
#include "net/android/network_change_notifier_factory_android.h"
#include "net/base/load_flags.h"
#include "net/base/net_errors.h"
#include "net/base/network_change_notifier.h"
#include "net/base/network_handle.h"
#include "net/http/http_response_headers.h"
#include "net/http/http_status_code.h"
#include "net/proxy_resolution/proxy_config_service.h"
#include "net/traffic_annotation/network_traffic_annotation.h"
#include "net/url_request/url_request.h"
#include "net/url_request/url_request_context.h"
#include "net/url_request/url_request_context_builder.h"
#include "url/gurl.h"

namespace chrome::android {
namespace {

using Result = ConnectivityCheckResult;
using Completion = base::OnceCallback<void(Result)>;

class ConnectivityRequest final : public net::URLRequest::Delegate {
 public:
  ConnectivityRequest(net::URLRequestContext& context,
                      const GURL& url,
                      base::TimeDelta timeout,
                      net::NetworkTrafficAnnotationTag annotation,
                      Completion complete)
      : complete_(std::move(complete)),
        request_(context.CreateRequest(url,
                                       net::DEFAULT_PRIORITY,
                                       this,
                                       annotation,
                                       net::handles::kInvalidNetworkHandle)) {
    request_->SetLoadFlags(net::LOAD_BYPASS_CACHE | net::LOAD_DISABLE_CACHE |
                           net::LOAD_DO_NOT_USE_EMBEDDED_IDENTITY);
    request_->set_disallow_credentials();
    timer_.Start(
        FROM_HERE, timeout,
        base::BindOnce(&ConnectivityRequest::Finish, base::Unretained(this),
                       CONNECTIVITY_CHECK_RESULT_TIMEOUT));
    request_->Start();
  }

  void OnReceivedRedirect(net::URLRequest* request,
                          const net::RedirectInfo& info,
                          bool* defer_redirect) override {
    *defer_redirect = true;
    Finish(CONNECTIVITY_CHECK_RESULT_NOT_CONNECTED);
  }

  void OnResponseStarted(net::URLRequest* request, int error) override {
    Result result = CONNECTIVITY_CHECK_RESULT_NOT_CONNECTED;
    if (error == net::ERR_TIMED_OUT) {
      result = CONNECTIVITY_CHECK_RESULT_TIMEOUT;
    } else if (error == net::OK && request->response_headers() &&
               request->response_headers()->response_code() ==
                   net::HTTP_NO_CONTENT) {
      result = CONNECTIVITY_CHECK_RESULT_CONNECTED;
    }
    Finish(result);
  }

  void OnReadCompleted(net::URLRequest* request, int bytes_read) override {
    Finish(CONNECTIVITY_CHECK_RESULT_NOT_CONNECTED);
  }

 private:
  void Finish(Result result) {
    if (!complete_) {
      return;
    }
    timer_.Stop();
    std::move(complete_).Run(result);
    base::SingleThreadTaskRunner::GetCurrentDefault()->DeleteSoon(FROM_HERE,
                                                                  this);
  }

  Completion complete_;
  std::unique_ptr<net::URLRequest> request_;
  base::OneShotTimer timer_;
};

class ConnectivityNetwork {
 public:
  ConnectivityNetwork() : io_thread_("ViumNetwork") {
    if (!io_thread_.StartWithOptions(
            base::Thread::Options(base::MessagePumpType::IO, 0))) {
      return;
    }
    if (!net::NetworkChangeNotifier::GetFactory()) {
      static base::NoDestructor<net::NetworkChangeNotifierFactoryAndroid>
          factory;
      net::NetworkChangeNotifier::SetFactory(factory.get());
    }
    notifier_ = net::NetworkChangeNotifier::CreateIfNeeded();
    auto proxy = net::ProxyConfigService::CreateSystemProxyConfigService(
        io_thread_.task_runner());
    io_thread_.task_runner()->PostTask(
        FROM_HERE, base::BindOnce(&ConnectivityNetwork::Initialize,
                                  base::Unretained(this), std::move(proxy)));
  }

  void Check(GURL url,
             base::TimeDelta timeout,
             net::NetworkTrafficAnnotationTag annotation,
             Completion complete) {
    if (!io_thread_.task_runner()) {
      std::move(complete).Run(CONNECTIVITY_CHECK_RESULT_ERROR);
      return;
    }
    io_thread_.task_runner()->PostTask(
        FROM_HERE, base::BindOnce(&ConnectivityNetwork::Begin,
                                  base::Unretained(this), std::move(url),
                                  timeout, annotation, std::move(complete)));
  }

 private:
  void Initialize(std::unique_ptr<net::ProxyConfigService> proxy) {
    net::URLRequestContextBuilder builder;
    builder.DisableHttpCache();
    builder.set_proxy_config_service(std::move(proxy));
    context_ = builder.Build();
  }

  void Begin(GURL url,
             base::TimeDelta timeout,
             net::NetworkTrafficAnnotationTag annotation,
             Completion complete) {
    if (!context_) {
      std::move(complete).Run(CONNECTIVITY_CHECK_RESULT_ERROR);
      return;
    }
    new ConnectivityRequest(*context_, url, timeout, annotation,
                            std::move(complete));
  }

  base::Thread io_thread_;
  std::unique_ptr<net::NetworkChangeNotifier> notifier_;
  std::unique_ptr<net::URLRequestContext> context_;
};

bool IsValidConnectivityUrl(const GURL& url) {
  return url.is_valid() && url.SchemeIsHTTPOrHTTPS() && !url.has_username() &&
         !url.has_password();
}

}  // namespace

static void JNI_ConnectivityChecker_CheckConnectivity(
    JNIEnv* env,
    const jni_zero::JavaRef<jobject>& profile,
    const std::string& url,
    int64_t timeout_millis,
    const jni_zero::JavaRef<jobject>& callback,
    int32_t annotation_hash) {
  Completion complete = base::BindPostTaskToCurrentDefault(base::BindOnce(
      [](jni_zero::ScopedJavaGlobalRef<jobject> callback, Result result) {
        Java_ConnectivityChecker_executeCallback(
            base::android::AttachCurrentThread(), callback, result);
      },
      jni_zero::ScopedJavaGlobalRef<jobject>(callback)));
  GURL destination(url);
  if (!profile || !IsValidConnectivityUrl(destination) || timeout_millis < 0) {
    std::move(complete).Run(CONNECTIVITY_CHECK_RESULT_ERROR);
    return;
  }
  static base::NoDestructor<ConnectivityNetwork> network;
  network->Check(
      std::move(destination), base::Milliseconds(timeout_millis),
      net::NetworkTrafficAnnotationTag::FromJavaAnnotation(annotation_hash),
      std::move(complete));
}

static bool JNI_ConnectivityChecker_IsUrlValid(const std::string& url) {
  return IsValidConnectivityUrl(GURL(url));
}

}  // namespace chrome::android

DEFINE_JNI(ConnectivityChecker)

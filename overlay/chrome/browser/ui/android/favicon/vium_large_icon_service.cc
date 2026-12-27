#include <cstddef>
#include <map>
#include <memory>
#include <string>
#include <utility>

#include "base/android/jni_android.h"
#include "base/android/jni_string.h"
#include "base/check.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/memory/ref_counted.h"
#include "base/memory/ref_counted_memory.h"
#include "base/memory/scoped_refptr.h"
#include "base/memory/weak_ptr.h"
#include "base/no_destructor.h"
#include "base/sequence_checker.h"
#include "chrome/browser/android/httpclient/public_asset_fetcher.h"
#include "chrome/browser/history/android/vium_profile_history.h"
#include "chrome/browser/image_fetcher/bounded_bitmap_decoder.h"
#include "components/favicon/android/large_icon_bridge.h"
#include "components/favicon/core/large_icon_service_impl.h"
#include "components/image_fetcher/core/image_decoder.h"
#include "components/image_fetcher/core/image_fetcher.h"
#include "components/image_fetcher/core/image_fetcher_metrics_reporter.h"
#include "components/image_fetcher/core/request_metadata.h"
#include "net/base/net_errors.h"
#include "ui/gfx/image/image.h"
#include "url/gurl.h"

#include "chrome/browser/ui/android/favicon/profile_jni_headers/FaviconProfile_jni.h"

namespace {

constexpr int kServerRequestSize = 32;
constexpr int kMaxIconDimension = 1024;
constexpr size_t kMaxIconDownloadBytes = 1024 * 1024;

bool IsFaviconServerUrl(const GURL& url) {
  return url.SchemeIs("https") && url.DomainIs("gstatic.com") &&
         !url.has_username() && !url.has_password();
}

class FaviconImageFetcher final : public image_fetcher::ImageFetcher {
 public:
  void FetchImageAndData(
      const GURL& url,
      image_fetcher::ImageDataFetcherCallback image_data_callback,
      image_fetcher::ImageFetcherCallback image_callback,
      image_fetcher::ImageFetcherParams params) override {
    vium::FetchPublicAsset(
        url, base::BindRepeating(&IsFaviconServerUrl),
        params.traffic_annotation(), kMaxIconDownloadBytes,
        base::BindOnce(
            [](base::WeakPtr<FaviconImageFetcher> fetcher,
               std::string client_name,
               image_fetcher::ImageDataFetcherCallback image_data_callback,
               image_fetcher::ImageFetcherCallback image_callback,
               vium::PublicAssetResponse response) {
              if (response.net_error != net::ERR_INVALID_URL) {
                image_fetcher::ImageFetcherMetricsReporter::
                    ReportRequestStatusCode(client_name,
                                            response.net_error == net::OK
                                                ? response.http_status
                                                : response.net_error);
              }
              if (fetcher) {
                fetcher->OnDownloaded(std::move(image_data_callback),
                                      std::move(image_callback),
                                      std::move(response));
              }
            },
            weak_factory_.GetWeakPtr(), params.uma_client_name(),
            std::move(image_data_callback), std::move(image_callback)));
  }

  image_fetcher::ImageDecoder* GetImageDecoder() override { return &decoder_; }

 private:
  void OnDownloaded(image_fetcher::ImageDataFetcherCallback image_data_callback,
                    image_fetcher::ImageFetcherCallback image_callback,
                    vium::PublicAssetResponse response) {
    image_fetcher::RequestMetadata metadata;
    metadata.net_error = response.net_error;
    metadata.mime_type = std::move(response.mime_type);
    metadata.content_location_header = std::move(response.content_location);
    if (response.net_error == net::OK) {
      metadata.http_response_code = response.http_status;
    }
    auto data =
        base::MakeRefCounted<base::RefCountedString>(std::move(response.body));
    auto alive = weak_factory_.GetWeakPtr();
    if (image_data_callback) {
      std::move(image_data_callback).Run(data, metadata);
    }
    if (!alive || !image_callback) {
      return;
    }

    decoder_.DecodeImage(std::move(data), gfx::Size(), nullptr,
                         base::BindOnce(
                             [](base::WeakPtr<FaviconImageFetcher> alive,
                                image_fetcher::ImageFetcherCallback callback,
                                const image_fetcher::RequestMetadata& metadata,
                                const gfx::Image& image) {
                               if (alive) {
                                 std::move(callback).Run(image, metadata);
                               }
                             },
                             alive, std::move(image_callback), metadata));
  }

  vium::BoundedBitmapDecoder decoder_{kMaxIconDimension};
  base::WeakPtrFactory<FaviconImageFetcher> weak_factory_{this};
};

class LocalLargeIconServices {
 public:
  favicon::LargeIconService* Get(const base::FilePath& directory) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    auto found = services_.find(directory);
    if (found != services_.end()) {
      return found->second.get();
    }
    auto* favicon_service = vium::GetLocalFaviconService(directory);
    if (!favicon_service) {
      return nullptr;
    }

    auto service = std::make_unique<favicon::LargeIconServiceImpl>(
        favicon_service, std::make_unique<FaviconImageFetcher>(),
        kServerRequestSize, favicon_base::IconType::kTouchIcon, "chrome");
    return services_.emplace(directory, std::move(service)).first->second.get();
  }

 private:
  SEQUENCE_CHECKER(sequence_checker_);
  std::map<base::FilePath, std::unique_ptr<favicon::LargeIconService>>
      services_;
};

}

namespace favicon {

LargeIconService* GetLargeIconServiceForJavaContext(
    const base::android::JavaRef<jobject>& java_context) {
  if (!java_context) {
    return nullptr;
  }
  JNIEnv* env = base::android::AttachCurrentThread();
  auto directory = Java_FaviconProfile_getDirectory(env, java_context);
  if (!directory) {
    return nullptr;
  }

  static base::NoDestructor<LocalLargeIconServices> services;
  return services->Get(
      base::FilePath(base::android::ConvertJavaStringToUTF8(env, directory)));
}

}

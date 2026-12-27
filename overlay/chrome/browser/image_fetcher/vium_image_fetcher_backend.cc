#include "components/image_fetcher/android/image_fetcher_bridge_backend.h"

#include <algorithm>
#include <cstdint>
#include <map>
#include <memory>
#include <string>
#include <utility>
#include <vector>

#include "base/android/jni_android.h"
#include "base/android/jni_string.h"
#include "base/android/jni_weak_ref.h"
#include "base/base_paths.h"
#include "base/files/file_path.h"
#include "base/functional/bind.h"
#include "base/memory/ref_counted_memory.h"
#include "base/no_destructor.h"
#include "base/path_service.h"
#include "base/sequence_checker.h"
#include "base/task/thread_pool.h"
#include "base/time/default_clock.h"
#include "chrome/browser/android/httpclient/public_asset_fetcher.h"
#include "chrome/browser/image_fetcher/bounded_bitmap_decoder.h"
#include "chrome/browser/profiles/android/vium_profile_preferences.h"
#include "components/image_fetcher/core/cache/image_cache.h"
#include "components/image_fetcher/core/cache/image_data_store_disk.h"
#include "components/image_fetcher/core/cache/image_metadata_store_leveldb.h"
#include "components/image_fetcher/core/image_fetcher_impl.h"
#include "components/image_fetcher/core/image_fetcher_metrics_reporter.h"
#include "components/image_fetcher/core/image_fetcher_service.h"
#include "components/image_fetcher/core/request_metadata.h"
#include "components/leveldb_proto/public/proto_database_provider.h"
#include "net/base/data_url.h"
#include "net/base/net_errors.h"
#include "services/network/public/cpp/shared_url_loader_factory.h"
#include "url/gurl.h"
#include "url/url_constants.h"

#include "components/embedder_support/android/simple_factory_key_jni/SimpleFactoryKeyHandle_jni.h"

namespace image_fetcher {
namespace {

constexpr int64_t kMaxDownloadedImageBytes = 32 * 1024 * 1024;
constexpr int kMaxDecodedImageDimension = 4096;

base::FilePath GetProfileDirectory(JNIEnv* env,
                                   const jni_zero::JavaRef<jobject>& key) {
  if (!key) {
    return {};
  }
  const base::FilePath directory(base::android::ConvertJavaStringToUTF8(
      env,
      simple_factory_key::Java_SimpleFactoryKeyHandle_getLocalProfileDirectory(
          env, key)));
  if (!directory.IsAbsolute() || directory.ReferencesParent()) {
    return {};
  }
  return directory;
}

base::FilePath GetCacheDirectory(const base::FilePath& directory) {
  base::FilePath cache_root;
  if (!base::PathService::Get(base::DIR_CACHE, &cache_root)) {
    return directory.AppendASCII("image_cache");
  }
  return cache_root.AppendASCII("vium_image_fetcher")
      .AppendASCII(ImageCache::HashUrlToKey(directory.value()));
}

void OnAssetDownloaded(ImageDataFetcherCallback callback,
                       const std::string& client,
                       vium::PublicAssetResponse response) {
  RequestMetadata metadata;
  metadata.net_error = response.net_error;
  if (response.http_status != 0) {
    metadata.http_response_code = response.http_status;
  }
  metadata.mime_type = std::move(response.mime_type);
  metadata.content_location_header = std::move(response.content_location);
  ImageFetcherMetricsReporter::ReportRequestStatusCode(
      client, metadata.net_error == net::OK ? metadata.http_response_code
                                            : metadata.net_error);
  std::move(callback).Run(
      base::MakeRefCounted<base::RefCountedString>(std::move(response.body)),
      metadata);
}

void FetchImageData(const GURL& url,
                    ImageDataFetcherCallback callback,
                    const ImageFetcherParams& params) {
  const size_t max_bytes = static_cast<size_t>(std::clamp<int64_t>(
      params.max_download_size().value_or(kMaxDownloadedImageBytes), 0,
      kMaxDownloadedImageBytes));
  if (url.SchemeIs(url::kDataScheme)) {
    RequestMetadata metadata;
    std::string data;
    std::string charset;
    if (!net::DataURL::Parse(url, &metadata.mime_type, &charset, &data)) {
      metadata.mime_type.clear();
      metadata.net_error = net::ERR_INVALID_URL;
    } else if (data.size() > max_bytes) {
      data.clear();
      metadata.net_error = net::ERR_FILE_TOO_BIG;
    }
    std::move(callback).Run(
        base::MakeRefCounted<base::RefCountedString>(std::move(data)),
        metadata);
    return;
  }

  auto finish = base::BindOnce(&OnAssetDownloaded, std::move(callback),
                               params.uma_client_name());
  if (max_bytes == 0) {
    vium::PublicAssetResponse response;
    response.net_error = net::ERR_FILE_TOO_BIG;
    std::move(finish).Run(std::move(response));
    return;
  }
  vium::FetchPublicAsset(url, {}, params.traffic_annotation(), max_bytes,
                         std::move(finish), params.block_local_requests());
}

std::unique_ptr<ImageFetcher> CreateNetworkFetcher() {
  return std::make_unique<ImageFetcherImpl>(
      std::make_unique<vium::BoundedBitmapDecoder>(kMaxDecodedImageDimension),
      nullptr, base::BindRepeating(&FetchImageData));
}

class RegularImageFetcher {
 public:
  explicit RegularImageFetcher(const base::FilePath& directory)
      : cache_directory_(GetCacheDirectory(directory)),
        database_(cache_directory_) {
    auto task_runner = base::ThreadPool::CreateSequencedTaskRunner(
        {base::MayBlock(), base::TaskPriority::USER_VISIBLE});
    auto* clock = base::DefaultClock::GetInstance();
    auto cache = base::MakeRefCounted<ImageCache>(
        std::make_unique<ImageDataStoreDisk>(cache_directory_, task_runner),
        std::make_unique<ImageMetadataStoreLevelDB>(
            &database_, cache_directory_, task_runner, clock),
        &vium::GetLocalProfilePreferences(directory), clock, task_runner);
    service_ = std::make_unique<ImageFetcherService>(CreateNetworkFetcher(),
                                                     std::move(cache), false);
  }

  ImageFetcherService* service() { return service_.get(); }

 private:
  const base::FilePath cache_directory_;
  leveldb_proto::ProtoDatabaseProvider database_;
  std::unique_ptr<ImageFetcherService> service_;
};

class LocalImageFetchers {
 public:
  ImageFetcherService* ForRegularProfile(const base::FilePath& directory) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    return regular_.try_emplace(directory, directory).first->second.service();
  }

  ImageFetcherService* ForPrivateProfile(
      JNIEnv* env,
      const jni_zero::JavaRef<jobject>& key) {
    DCHECK_CALLED_ON_VALID_SEQUENCE(sequence_checker_);
    std::erase_if(private_, [env](const PrivateEntry& entry) {
      return !entry.key.get(env);
    });
    for (const auto& entry : private_) {
      if (env->IsSameObject(key.obj(), entry.key.get(env).obj())) {
        return entry.service.get();
      }
    }
    private_.push_back({JavaObjectWeakGlobalRef(env, key),
                        std::make_unique<ImageFetcherService>(
                            CreateNetworkFetcher(), nullptr, true)});
    return private_.back().service.get();
  }

 private:
  struct PrivateEntry {
    JavaObjectWeakGlobalRef key;
    std::unique_ptr<ImageFetcherService> service;
  };

  SEQUENCE_CHECKER(sequence_checker_);
  std::map<base::FilePath, RegularImageFetcher> regular_;
  std::vector<PrivateEntry> private_;
};

}

ImageFetcherService* GetImageFetcherServiceForJavaKey(
    const jni_zero::JavaRef<jobject>& key) {
  JNIEnv* env = base::android::AttachCurrentThread();
  auto directory = GetProfileDirectory(env, key);
  if (directory.empty()) {
    return nullptr;
  }

  static base::NoDestructor<LocalImageFetchers> services;
  if (simple_factory_key::Java_SimpleFactoryKeyHandle_isOffTheRecord(env,
                                                                     key)) {
    return services->ForPrivateProfile(env, key);
  }
  return services->ForRegularProfile(directory);
}

std::string GetImageFetcherPathForJavaKey(const jni_zero::JavaRef<jobject>& key,
                                          const base::FilePath& relative_path) {
  JNIEnv* env = base::android::AttachCurrentThread();
  auto directory = GetProfileDirectory(env, key);
  if (directory.empty() ||
      simple_factory_key::Java_SimpleFactoryKeyHandle_isOffTheRecord(env,
                                                                     key)) {
    return {};
  }
  return GetCacheDirectory(directory).Append(relative_path).value();
}

data_decoder::DataDecoder* GetImageFetcherDataDecoder() {
  return nullptr;
}

}

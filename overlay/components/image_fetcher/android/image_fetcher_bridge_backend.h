#ifndef COMPONENTS_IMAGE_FETCHER_ANDROID_IMAGE_FETCHER_BRIDGE_BACKEND_H_
#define COMPONENTS_IMAGE_FETCHER_ANDROID_IMAGE_FETCHER_BRIDGE_BACKEND_H_

#include <jni.h>

#include <string>

#include "base/android/scoped_java_ref.h"

namespace base {
class FilePath;
}

namespace data_decoder {
class DataDecoder;
}

namespace image_fetcher {

class ImageFetcherService;

ImageFetcherService* GetImageFetcherServiceForJavaKey(
    const jni_zero::JavaRef<jobject>& key);

std::string GetImageFetcherPathForJavaKey(const jni_zero::JavaRef<jobject>& key,
                                          const base::FilePath& relative_path);

data_decoder::DataDecoder* GetImageFetcherDataDecoder();

}

#endif

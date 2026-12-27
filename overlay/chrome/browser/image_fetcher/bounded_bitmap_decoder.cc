#include "chrome/browser/image_fetcher/bounded_bitmap_decoder.h"

#include <utility>

#include "base/functional/bind.h"
#include "base/location.h"
#include "base/task/thread_pool.h"
#include "third_party/skia/include/codec/SkCodec.h"
#include "third_party/skia/include/core/SkBitmap.h"
#include "third_party/skia/include/core/SkData.h"
#include "third_party/skia/include/core/SkImageInfo.h"
#include "ui/gfx/image/image.h"

namespace vium {
namespace {

gfx::Image DecodeBitmap(image_fetcher::ImageData data, int max_dimension) {
  if (!data || data->size() == 0) {
    return {};
  }
  auto codec = SkCodec::MakeFromData(
      SkData::MakeWithoutCopy(data->data(), data->size()));
  if (!codec) {
    return {};
  }

  const SkISize size = codec->dimensions();
  if (size.isEmpty() || size.width() > max_dimension ||
      size.height() > max_dimension) {
    return {};
  }

  SkBitmap bitmap;
  const auto info = SkImageInfo::MakeN32Premul(size.width(), size.height());
  if (!bitmap.tryAllocPixels(info) ||
      codec->getPixels(info, bitmap.getPixels(), bitmap.rowBytes()) !=
          SkCodec::kSuccess) {
    return {};
  }
  return gfx::Image::CreateFrom1xBitmap(bitmap);
}

}

BoundedBitmapDecoder::BoundedBitmapDecoder(int max_dimension)
    : max_dimension_(max_dimension) {}

void BoundedBitmapDecoder::DecodeImage(
    image_fetcher::ImageData data,
    const gfx::Size&,
    data_decoder::DataDecoder*,
    image_fetcher::ImageDecodedCallback callback) {
  base::ThreadPool::PostTaskAndReplyWithResult(
      FROM_HERE, {base::TaskPriority::USER_VISIBLE},
      base::BindOnce(&DecodeBitmap, std::move(data), max_dimension_),
      std::move(callback));
}

}

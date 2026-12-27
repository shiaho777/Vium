#ifndef CHROME_BROWSER_IMAGE_FETCHER_BOUNDED_BITMAP_DECODER_H_
#define CHROME_BROWSER_IMAGE_FETCHER_BOUNDED_BITMAP_DECODER_H_

#include "components/image_fetcher/core/image_decoder.h"

namespace vium {

class BoundedBitmapDecoder final : public image_fetcher::ImageDecoder {
 public:
  explicit BoundedBitmapDecoder(int max_dimension);

  void DecodeImage(image_fetcher::ImageData data,
                   const gfx::Size& frame_size,
                   data_decoder::DataDecoder* data_decoder,
                   image_fetcher::ImageDecodedCallback callback) override;

 private:
  const int max_dimension_;
};

}

#endif

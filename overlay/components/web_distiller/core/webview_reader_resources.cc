#include "components/web_distiller/core/webview_reader_resources.h"

#include <cstdint>

#include "base/android/apk_assets.h"
#include "base/files/file.h"
#include "base/files/memory_mapped_file.h"
#include "base/no_destructor.h"
#include "base/numerics/safe_conversions.h"
#include "ui/base/resource/data_pack.h"
#include "ui/base/resource/resource_bundle.h"

namespace web_distiller {

std::string LoadWebViewReaderResource(int resource_id) {
  static base::NoDestructor<ui::DataPack> pack(ui::kScaleFactorNone);
  static const bool loaded = [] {
    base::MemoryMappedFile::Region region;
    int fd = base::android::OpenApkAsset("assets/vium_reader.pak", &region);
    return fd >= 0 && pack->LoadFromFileRegion(base::File(fd), region);
  }();
  if (!loaded) {
    return {};
  }
  auto data = pack->GetStringView(base::checked_cast<uint16_t>(resource_id));
  return data ? ui::ResourceBundle::DecodeDataResourceString(*data)
              : std::string();
}

}

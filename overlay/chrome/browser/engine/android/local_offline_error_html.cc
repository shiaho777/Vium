#include <string>

#include "base/android/apk_assets.h"
#include "base/android/jni_string.h"
#include "base/files/file.h"
#include "base/files/memory_mapped_file.h"
#include "base/no_destructor.h"
#include "components/error_page/common/error.h"
#include "components/error_page/common/localized_error.h"
#include "components/neterror/resources/grit/webview_error_page.h"
#include "components/strings/grit/components_strings.h"
#include "net/base/net_errors.h"
#include "ui/base/l10n/l10n_util.h"
#include "ui/base/resource/data_pack.h"
#include "ui/base/webui/web_ui_util.h"
#include "url/gurl.h"

#include "chrome/browser/engine/android/offline_error_html_jni/ViumOfflineErrorHtml_jni.h"

namespace vium {

static std::string JNI_ViumOfflineErrorHtml_Create(const std::string& url,
                                                   const std::string& locale,
                                                   bool incognito,
                                                   bool can_save,
                                                   bool auto_fetch,
                                                   bool allow_dinosaur) {
  static base::NoDestructor<ui::DataPack> pack(ui::kScaleFactorNone);
  static const bool loaded = [] {
    base::MemoryMappedFile::Region region;
    int fd = base::android::OpenApkAsset("assets/vium_neterror.pak", &region);
    return fd >= 0 && pack->LoadFromFileRegion(base::File(fd), region);
  }();
  if (!loaded) {
    return {};
  }
  auto html = pack->GetStringView(IDR_VIUM_NET_ERROR_HTML);
  if (!html) {
    return {};
  }
  auto page = error_page::LocalizedError::GetPageState(
      net::ERR_INTERNET_DISCONNECTED, error_page::Error::kNetErrorDomain,
      GURL(url), false, false, false, false, incognito, auto_fetch, false,
      locale, false, nullptr);
  if (!can_save) {
    page.strings.Remove("savePageLater");
    page.strings.Remove("downloadButton");
  }
  if (!allow_dinosaur) {
    page.strings.Set("disabledEasterEgg",
                     l10n_util::GetStringUTF16(IDS_ERRORPAGE_FUN_DISABLED));
  }
  return webui::GetLocalizedHtml(*html, page.strings);
}

}

DEFINE_JNI(ViumOfflineErrorHtml)

#include "components/favicon/android/large_icon_bridge.h"

#include "components/favicon/content/large_icon_service_getter.h"
#include "content/public/browser/android/browser_context_handle.h"

namespace favicon {

LargeIconService* GetLargeIconServiceForJavaContext(
    const base::android::JavaRef<jobject>& java_context) {
  auto* context = content::BrowserContextFromJavaHandle(java_context);
  return context ? GetLargeIconService(context) : nullptr;
}

}

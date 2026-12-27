#ifndef CHROME_BROWSER_SEARCH_ENGINES_ANDROID_VIUM_PROFILE_SEARCH_SERVICES_H_
#define CHROME_BROWSER_SEARCH_ENGINES_ANDROID_VIUM_PROFILE_SEARCH_SERVICES_H_

namespace base {
class FilePath;
}

class TemplateURLService;

namespace vium {

TemplateURLService& GetLocalTemplateUrlService(const base::FilePath& directory);

}

#endif

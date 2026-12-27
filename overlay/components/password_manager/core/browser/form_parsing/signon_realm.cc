#include "components/password_manager/core/browser/form_parsing/signon_realm.h"

#include "url/gurl.h"

namespace password_manager {

std::string GetSignonRealm(const GURL& url) {
  GURL::Replacements rep;
  rep.ClearUsername();
  rep.ClearPassword();
  rep.ClearQuery();
  rep.ClearRef();
  rep.SetPathStr("");
  return url.ReplaceComponents(rep).spec();
}

}  // namespace password_manager

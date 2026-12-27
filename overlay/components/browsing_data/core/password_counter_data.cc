#include "components/browsing_data/core/password_counter_data.h"

#include <algorithm>

#include "net/base/registry_controlled_domains/registry_controlled_domain.h"

namespace browsing_data {

PasswordCounterData CountPasswordData(
    std::vector<password_manager::StoredCredential> results,
    base::Time start,
    base::Time end) {
  std::erase_if(
      results, [start, end](const password_manager::StoredCredential& form) {
        return (form.date_created < start || form.date_created >= end);
      });
  PasswordCounterData data;
  data.count = results.size();
  std::sort(results.begin(), results.end(),
            [](const password_manager::StoredCredential& a,
               const password_manager::StoredCredential& b) {
              return a.times_used_in_html_form > b.times_used_in_html_form;
            });

  std::vector<std::string> sorted_domains;
  for (const auto& result : results) {
    std::string domain = net::registry_controlled_domains::GetDomainAndRegistry(
        result.url,
        net::registry_controlled_domains::INCLUDE_PRIVATE_REGISTRIES);
    if (domain.empty()) {
      domain = result.url.GetHost();
    }
    sorted_domains.emplace_back(domain);
  }
  // Only consecutive duplicates are removed below. Since we're only listing two
  // example domains, this guarantees that the two examples given will not be
  // the same, but there may still be duplicate domains stored in the
  // sorted_domains vector.
  sorted_domains.erase(
      std::unique(sorted_domains.begin(), sorted_domains.end()),
      sorted_domains.end());
  if (sorted_domains.size() > 0) {
    data.domain_examples.emplace_back(sorted_domains[0]);
  }
  if (sorted_domains.size() > 1) {
    data.domain_examples.emplace_back(sorted_domains[1]);
  }

  return data;
}

}  // namespace browsing_data

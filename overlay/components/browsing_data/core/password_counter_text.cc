#include "components/browsing_data/core/password_counter_text.h"

#include "base/check_op.h"
#include "base/notreached.h"
#include "base/numerics/safe_conversions.h"
#include "base/strings/string_util.h"
#include "base/strings/utf_string_conversions.h"
#include "components/strings/grit/components_strings.h"
#include "ui/base/l10n/l10n_util.h"

namespace browsing_data {
namespace {

// Creates a string like "for a.com, b.com, and 4 more" for the password
// counter.
std::u16string CreatePasswordDomainExamples(
    int64_t password_count,
    const std::vector<std::string> domain_examples) {
  DCHECK_GE(password_count,
            base::checked_cast<int64_t>(domain_examples.size()));
  DCHECK_EQ(domain_examples.empty(), password_count == 0);
  std::vector<std::u16string> replacements;

  replacements.emplace_back(base::UTF8ToUTF16(domain_examples[0]));
  if (domain_examples.size() > 1) {
    replacements.emplace_back(base::UTF8ToUTF16(domain_examples[1]));
  }
  if (password_count > 2 && domain_examples.size() > 1) {
    replacements.emplace_back(l10n_util::GetPluralStringFUTF16(
        IDS_DEL_PASSWORDS_COUNTER_AND_X_MORE, password_count - 2));
  }
  std::u16string domains_list = base::ReplaceStringPlaceholders(
      l10n_util::GetPluralStringFUTF16(IDS_DEL_PASSWORDS_DOMAINS_DISPLAY,
                                       (domain_examples.size() > 1)
                                           ? password_count
                                           : domain_examples.size()),
      replacements, nullptr);
  return domains_list;
}

}  // namespace

std::u16string FormatPasswordCounterText(
    int64_t profile_passwords,
    const std::vector<std::string>& profile_examples,
    bool synced,
    int64_t account_passwords,
    const std::vector<std::string>& account_examples) {
  std::vector<std::u16string> parts;

  if (profile_passwords) {
    parts.emplace_back(base::ReplaceStringPlaceholders(
        l10n_util::GetPluralStringFUTF16(synced
                                             ? IDS_DEL_PASSWORDS_COUNTER_SYNCED
                                             : IDS_DEL_PASSWORDS_COUNTER,
                                         profile_passwords),
        CreatePasswordDomainExamples(profile_passwords, profile_examples),
        nullptr));
  }

  if (account_passwords) {
    parts.emplace_back(base::ReplaceStringPlaceholders(
        l10n_util::GetPluralStringFUTF16(IDS_DEL_ACCOUNT_PASSWORDS_COUNTER,
                                         account_passwords),
        CreatePasswordDomainExamples(account_passwords, account_examples),
        nullptr));
  }

  switch (parts.size()) {
    case 0:
      return l10n_util::GetStringUTF16(
          IDS_DEL_PASSWORDS_AND_SIGNIN_DATA_COUNTER_NONE);
    case 1:
      return parts[0];
    case 2:
      return l10n_util::GetStringFUTF16(
          IDS_DEL_PASSWORDS_AND_SIGNIN_DATA_COUNTER_COMBINATION, parts[0],
          parts[1]);
    default:
      NOTREACHED();
  }
}

}  // namespace browsing_data

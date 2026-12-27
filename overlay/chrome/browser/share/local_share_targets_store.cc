#include <algorithm>
#include <cstdint>
#include <iterator>
#include <map>
#include <string>
#include <vector>

#include "base/android/jni_array.h"
#include "base/android/jni_string.h"
#include "base/check_op.h"
#include "base/i18n/android_locale.h"
#include "chrome/browser/share/default_ranking.h"
#include "chrome/browser/share/share_target_ranking.h"

#include "chrome/browser/share/local_share_targets_store_jni/LocalShareTargetsStore_jni.h"

namespace sharing {

static std::vector<std::string> JNI_LocalShareTargetsStore_Rank(
    const std::string& type,
    const std::vector<std::string>& available,
    const std::vector<std::string>& previous,
    const std::vector<std::string>& history_targets,
    const std::vector<int32_t>& totals,
    const std::vector<int32_t>& recent_totals,
    int32_t fold,
    int32_t length) {
  CHECK_GT(length, 0);
  CHECK_EQ(history_targets.size(), totals.size());
  CHECK_EQ(history_targets.size(), recent_totals.size());

  std::map<std::string, int> history;
  std::map<std::string, int> recent_history;
  for (size_t index = 0; index < history_targets.size(); ++index) {
    history.emplace(history_targets[index], totals[index]);
    if (recent_totals[index] > 0) {
      recent_history.emplace(history_targets[index], recent_totals[index]);
    }
  }

  auto ranking = previous.empty()
                     ? DefaultRankingForLocaleAndType(
                           std::string(base::i18n::GetAndroidDefaultLocale().tag_string()), type)
                     : previous;
  size_t target_count = static_cast<size_t>(length - 1);
  for (const auto& target : available) {
    if (ranking.size() >= target_count) {
      break;
    }
    if (!std::ranges::contains(ranking, target)) {
      ranking.push_back(target);
    }
  }
  if (ranking.size() < target_count) {
    ranking.resize(target_count);
  }

  std::vector<std::string> visible;
  std::vector<std::string> persisted;
  ComputeShareTargetRanking(history, recent_history, ranking, available,
                            static_cast<size_t>(std::clamp(fold, 1, length)),
                            static_cast<size_t>(length), &visible, &persisted);
  std::ranges::move(persisted, std::back_inserter(visible));
  return visible;
}

}

DEFINE_JNI(LocalShareTargetsStore)

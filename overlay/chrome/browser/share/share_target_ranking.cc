#include "chrome/browser/share/share_target_ranking.h"

#include <algorithm>
#include <iterator>
#include <utility>

#include "base/check.h"
#include "base/check_op.h"
#include "base/containers/span.h"
#include "base/containers/to_vector.h"

namespace sharing {
namespace {

std::vector<std::string> OrderByUses(const std::vector<std::string>& ranking,
                                     const std::map<std::string, int>& uses) {
  std::vector<std::string> ordered_ranking(ranking.begin(), ranking.end());
  std::sort(ordered_ranking.begin(), ordered_ranking.end(),
            [&](const std::string& a, const std::string& b) -> bool {
              int ua = 0;
              int ub = 0;
              if (auto it = uses.find(a); it != uses.end()) {
                ua = it->second;
              }
              if (auto it = uses.find(b); it != uses.end()) {
                ub = it->second;
              }
              return ua > ub;
            });
  return ordered_ranking;
}

std::string HighestUnshown(const std::vector<std::string>& ranking,
                           const std::map<std::string, int>& uses,
                           size_t length) {
  CHECK_GT(length, 0u);
  std::vector<std::string> unshown =
      base::ToVector(base::span(ranking).subspan(length));
  return !unshown.empty() ? OrderByUses(unshown, uses).front() : "";
}

std::string LowestShown(const std::vector<std::string>& ranking,
                        const std::map<std::string, int>& uses,
                        size_t length) {
  CHECK_GT(length, 0u);
  std::vector<std::string> shown =
      base::ToVector(base::span(ranking).first(length));
  return !shown.empty() ? OrderByUses(shown, uses).back() : "";
}

void SwapRankingElement(std::vector<std::string>& ranking,
                        const std::string& from,
                        const std::string& to) {
  auto from_loc = std::ranges::find(ranking, from);
  auto to_loc = std::ranges::find(ranking, to);

  CHECK(from_loc != ranking.end());
  CHECK(to_loc != ranking.end());

  *from_loc = to;
  *to_loc = from;
}

std::vector<std::string> ReplaceUnavailableEntries(
    const std::vector<std::string>& ranking,
    const std::vector<std::string>& available) {
  std::vector<std::string> result;
  std::ranges::transform(
      ranking, std::back_inserter(result), [&](const std::string& e) {
        return std::ranges::contains(available, e) ? e : std::string();
      });
  return result;
}

void FillGaps(std::vector<std::string>& ranking,
              const std::vector<std::string>& available,
              base::span<const std::string> old_above_fold,
              size_t length) {
  auto above = base::span(ranking).first(old_above_fold.size());
  std::vector<std::string> unused_available;
  auto add_candidate = [&](const std::string& app) {
    if (!app.empty() && !std::ranges::contains(above, app) &&
        !std::ranges::contains(unused_available, app)) {
      unused_available.push_back(app);
    }
  };
  for (const auto& app : base::span(ranking).subspan(old_above_fold.size())) {
    add_candidate(app);
  }
  for (const auto& app : available) {
    add_candidate(app);
  }
  ranking.resize(old_above_fold.size());
  ranking.resize(length);

  for (size_t i = 0; i < length; ++i) {
    if (!ranking[i].empty()) {
      continue;
    }
    auto it = unused_available.begin();
    if (i < old_above_fold.size()) {
      it = std::ranges::find(unused_available, old_above_fold[i]);
      if (it == unused_available.end()) {
        it = std::ranges::find_if(unused_available, [&](const std::string& c) {
          return !std::ranges::contains(old_above_fold, c);
        });
      }
    }
    if (it != unused_available.end()) {
      ranking[i] = std::move(*it);
      unused_available.erase(it);
    }
  }
}

std::vector<std::string> MaybeUpdateRankingFromHistory(
    const std::vector<std::string>& old_ranking,
    const std::map<std::string, int>& recent_share_history,
    const std::map<std::string, int>& all_share_history,
    size_t length) {
  const double DAMPENING = 1.1;

  if (length == 0) {
    return old_ranking;
  }

  const std::string lowest_shown_recent =
      LowestShown(old_ranking, recent_share_history, length);
  const std::string lowest_shown_all =
      LowestShown(old_ranking, all_share_history, length);
  const std::string highest_unshown_recent =
      HighestUnshown(old_ranking, recent_share_history, length);
  const std::string highest_unshown_all =
      HighestUnshown(old_ranking, all_share_history, length);

  std::vector<std::string> new_ranking = old_ranking;

  auto recent_count_for = [&](const std::string& key) {
    if (auto it = recent_share_history.find(key);
        it != recent_share_history.end()) {
      return it->second;
    }
    return 0;
  };

  auto all_count_for = [&](const std::string& key) {
    if (auto it = all_share_history.find(key); it != all_share_history.end()) {
      return it->second;
    }
    return 0;
  };

  if (!highest_unshown_recent.empty() &&
      recent_count_for(highest_unshown_recent) >
          recent_count_for(lowest_shown_recent) * DAMPENING) {
    SwapRankingElement(new_ranking, lowest_shown_recent,
                       highest_unshown_recent);
  } else if (!highest_unshown_all.empty() &&
             all_count_for(highest_unshown_all) >
                 all_count_for(lowest_shown_all) * DAMPENING) {
    SwapRankingElement(new_ranking, lowest_shown_all, highest_unshown_all);
  }

  CHECK_EQ(old_ranking.size(), new_ranking.size());
  return new_ranking;
}

#if DCHECK_IS_ON()
bool EveryElementInList(const std::vector<std::string>& ranking,
                        const std::vector<std::string>& available) {
  for (const auto& e : ranking) {
    if (!e.empty() && !std::ranges::contains(available, e)) {
      return false;
    }
  }
  return true;
}

bool ElementIndexesAreUnchanged(const std::vector<std::string>& display,
                                const std::vector<std::string>& old,
                                size_t length) {
  for (size_t i = 0u; i < display.size() && i < length; ++i) {
    if (!display[i].empty() &&
        std::ranges::contains(base::span(old).first(length),
                              display[i]) &&
        display[i] != old[i]) {
      return false;
    }
  }
  return true;
}

bool AtMostOneSlotChanged(const std::vector<std::string>& old_ranking,
                          const std::vector<std::string>& new_ranking,
                          size_t length) {
  bool change_seen = false;
  for (size_t i = 0; i < old_ranking.size() && i < length; ++i) {
    if (old_ranking[i] != new_ranking[i]) {
      if (change_seen)
        return false;
      else
        change_seen = true;
    }
  }
  return true;
}

#endif

std::vector<std::string> AddMissingItemsFromHistory(
    const std::vector<std::string>& existing,
    const std::map<std::string, int>& history) {
  std::vector<std::string> updated = existing;
  for (const auto& item : history) {
    if (!std::ranges::contains(updated, item.first)) {
      updated.push_back(item.first);
    }
  }
  return updated;
}

}

void ComputeShareTargetRanking(
    const std::map<std::string, int>& all_share_history,
    const std::map<std::string, int>& recent_share_history,
    const std::vector<std::string>& old_ranking,
    const std::vector<std::string>& available_on_system,
    size_t fold,
    size_t length,
    std::vector<std::string>* display_ranking,
    std::vector<std::string>* persisted_ranking) {
  CHECK_GT(fold, 0u);
  CHECK_GT(length, 0u);
  CHECK_LE(fold, length);
  CHECK_GE(old_ranking.size(), length - 1);

  const size_t above_fold = std::min(fold, length - 1);

  auto augmented_old_ranking = AddMissingItemsFromHistory(
      AddMissingItemsFromHistory(old_ranking, all_share_history),
      recent_share_history);

  std::vector<std::string> new_ranking =
      MaybeUpdateRankingFromHistory(augmented_old_ranking, recent_share_history,
                                    all_share_history, above_fold);

  auto computed_display_ranking =
      ReplaceUnavailableEntries(new_ranking, available_on_system);

  FillGaps(computed_display_ranking, available_on_system,
           base::span(old_ranking).first(above_fold), length - 1);

  computed_display_ranking.resize(length);
  computed_display_ranking[length - 1] = kMoreShareTarget;

  *persisted_ranking = new_ranking;
  *display_ranking = computed_display_ranking;

#if DCHECK_IS_ON()
  {
    std::vector<std::string> available = available_on_system;
    available.push_back(kMoreShareTarget);

    CHECK(EveryElementInList(*display_ranking, available),
          base::NotFatalUntil::M163);
    CHECK(ElementIndexesAreUnchanged(*display_ranking, old_ranking, above_fold),
          base::NotFatalUntil::M163);
    CHECK(AtMostOneSlotChanged(old_ranking, *persisted_ranking, above_fold),
          base::NotFatalUntil::M163);

    CHECK(std::ranges::contains(*display_ranking, kMoreShareTarget),
          base::NotFatalUntil::M163);
  }
#endif  // DCHECK_IS_ON()

  CHECK_EQ(display_ranking->size(), length);
  CHECK_GE(persisted_ranking->size(), length - 1);
}
}

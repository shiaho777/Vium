#ifndef CHROME_BROWSER_SHARE_SHARE_TARGET_RANKING_H_
#define CHROME_BROWSER_SHARE_SHARE_TARGET_RANKING_H_

#include <cstddef>
#include <map>
#include <string>
#include <vector>

namespace sharing {

inline constexpr char kMoreShareTarget[] = "$more";

void ComputeShareTargetRanking(
    const std::map<std::string, int>& all_share_history,
    const std::map<std::string, int>& recent_share_history,
    const std::vector<std::string>& old_ranking,
    const std::vector<std::string>& available_on_system,
    size_t fold,
    size_t length,
    std::vector<std::string>* display_ranking,
    std::vector<std::string>* persisted_ranking);

}

#endif

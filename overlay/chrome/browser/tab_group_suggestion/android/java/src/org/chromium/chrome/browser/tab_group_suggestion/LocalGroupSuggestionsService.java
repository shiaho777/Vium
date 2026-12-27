package org.chromium.chrome.browser.tab_group_suggestion;

import org.chromium.base.JniOnceCallback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tabmodel.TabModel;
import org.chromium.chrome.browser.tabmodel.TabModelSelectorSupplier;
import org.chromium.components.visited_url_ranking.url_grouping.CachedSuggestions;
import org.chromium.components.visited_url_ranking.url_grouping.GroupSuggestion;
import org.chromium.components.visited_url_ranking.url_grouping.GroupSuggestions;
import org.chromium.components.visited_url_ranking.url_grouping.GroupSuggestionsService;
import org.chromium.components.visited_url_ranking.url_grouping.UserResponse;
import org.chromium.components.visited_url_ranking.url_grouping.UserResponseMetadata;
import org.chromium.url.GURL;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@NullMarked
public final class LocalGroupSuggestionsService implements GroupSuggestionsService {
    private final Set<List<Integer>> mDismissed = new HashSet<>();
    private int mNextSuggestionId = 1;

    public @Nullable CachedSuggestions getSuggestionsForTab(Tab tab) {
        var window = tab.getWindowAndroid();
        var supplier = window == null ? null : TabModelSelectorSupplier.from(window);
        var selector = supplier == null ? null : supplier.get();
        if (selector == null || tab.isOffTheRecord() || tab.getTabGroupId() != null) return null;
        TabModel model = selector.getModel(false);
        if (model.getTabById(tab.getId()) != tab) return null;
        GURL url = tab.getUrl();
        if (!(url.getScheme().equals("http") || url.getScheme().equals("https"))) return null;
        GURL origin = url.getOrigin();
        var tabIds = new ArrayList<Integer>();
        tabIds.add(tab.getId());
        for (int i = 0; i < model.getCount(); i++) {
            Tab candidate = model.getTabAt(i);
            if (candidate == null || candidate == tab || candidate.isClosing()
                    || candidate.getTabGroupId() != null
                    || !candidate.getUrl().getOrigin().equals(origin)) continue;
            tabIds.add(candidate.getId());
        }
        if (tabIds.size() < 2) return null;
        List<Integer> signature = new ArrayList<>(tabIds);
        Collections.sort(signature);
        if (mDismissed.contains(signature)) return null;
        int suggestionId = mNextSuggestionId++;
        int[] ids = new int[tabIds.size()];
        for (int i = 0; i < ids.length; i++) ids[i] = tabIds.get(i);
        GroupSuggestion suggestion = new GroupSuggestion(
                ids, suggestionId, 4,
                origin.getHost(), "Group recently opened tabs?",
                "Organize recently opened tabs from the same website.");
        return new CachedSuggestions(new GroupSuggestions(List.of(suggestion)),
                new JniOnceCallback<UserResponseMetadata>() {
                    private boolean mFinished;

                    @Override
                    public void onResult(UserResponseMetadata response) {
                        if (mFinished) return;
                        mFinished = true;
                        if (response.mUserResponse == UserResponse.REJECTED
                                || response.mUserResponse == UserResponse.ACCEPTED
                                || response.mUserResponse == UserResponse.IGNORED) {
                            mDismissed.add(signature);
                        }
                    }

                    @Override
                    public void destroy() {
                        mFinished = true;
                    }
                });
    }

    @Override public void didAddTab(int tabId, int tabLaunchType) {}
    @Override public void didSelectTab(int tabId, GURL url, int type, int lastTabId) {}
    @Override public void willCloseTab(int tabId) {}
    @Override public void tabClosureUndone(int tabId) {}
    @Override public void tabClosureCommitted(int tabId) {
        mDismissed.removeIf(ids -> ids.contains(tabId));
    }
    @Override public void didEnterTabSwitcher() {}
    @Override public void onDidFinishNavigation(int tabId, int transitionType) {}
    @Override public void registerDelegate(Delegate delegate, int windowId) {}
    @Override public void unregisterDelegate(Delegate delegate) {}
    @Override public @Nullable CachedSuggestions getCachedSuggestions(int windowId) {
        return null;
    }
}

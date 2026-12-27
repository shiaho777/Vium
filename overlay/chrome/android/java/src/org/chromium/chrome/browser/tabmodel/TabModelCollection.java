package org.chromium.chrome.browser.tabmodel;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.components.split_tabs.SplitTabId;
import org.chromium.components.split_tabs.SplitTabVisualData;
import org.chromium.components.tab_groups.TabGroupColorId;
import org.chromium.components.tab_groups.TabGroupId;

import java.util.List;

@NullMarked
interface TabModelCollection {
    void destroy();

    int moveTabRecursive(
            int currentIndex, int newIndex, @Nullable TabGroupId tabGroupId, boolean isPinned);

    int addTabRecursive(
            Tab tab,
            int index,
            @Nullable TabGroupId tabGroupId,
            boolean isAttachingGroup,
            boolean isPinned);

    void removeTab(Tab tab);

    void createTabGroup(
            TabGroupId tabGroupId, String title, @TabGroupColorId int colorId, boolean isCollapsed);

    int moveTabGroupTo(TabGroupId tabGroupId, int newIndex);

    List<Tab> getTabsInGroup(TabGroupId tabGroupId);

    int getTabCountForGroup(TabGroupId tabGroupId);

    boolean tabGroupExists(TabGroupId tabGroupId);

    int getIndividualTabAndGroupCount();

    int getTabGroupCount();

    int getIndexOfTabInGroup(Tab tab, TabGroupId tabGroupId);

    void updateTabGroupVisualData(
            TabGroupId tabGroupId,
            @Nullable String title,
            @Nullable @TabGroupColorId Integer colorId,
            @Nullable Boolean isCollapsed);

    String getTabGroupTitle(TabGroupId tabGroupId);

    int getTabGroupColor(TabGroupId tabGroupId);

    boolean getTabGroupCollapsed(TabGroupId tabGroupId);

    boolean detachedTabGroupExists(TabGroupId tabGroupId);

    void closeDetachedTabGroup(TabGroupId tabGroupId);

    @Nullable List<Tab> getAllTabs();

    List<TabGroupId> getAllTabGroupIds();

    List<Tab> getRepresentativeTabList();

    void setLastShownTabForGroup(TabGroupId tabGroupId, @Nullable Tab tab);

    @Nullable Tab getLastShownTabForGroup(TabGroupId tabGroupId);

    int getIndexOfFirstNonPinnedTab();

    void createSplit(SplitTabId splitTabId, List<Tab> tabs, SplitTabVisualData visualData);

    List<Tab> unsplit(SplitTabId splitTabId);

    @Nullable SplitTabData getSplitTabData(SplitTabId splitTabId);

    List<SplitTabId> listSplits();
}

package org.chromium.chrome.browser.tabmodel;

import org.chromium.base.MathUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.components.split_tabs.SplitTabId;
import org.chromium.components.split_tabs.SplitTabVisualData;
import org.chromium.components.tab_groups.TabGroupColorId;
import org.chromium.components.tab_groups.TabGroupId;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@NullMarked
final class LocalTabModelCollection implements TabModelCollection {
    private static final class Entry {
        final Tab tab;
        @Nullable TabGroupId groupId;
        boolean pinned;
        @Nullable SplitTabId splitId;

        Entry(Tab tab, @Nullable TabGroupId groupId, boolean pinned) {
            this.tab = tab;
            this.groupId = groupId;
            this.pinned = pinned;
        }

        void publishProperties() {
            tab.updateParentCollectionProperties(
                    pinned, groupId == null ? null : groupId.getToken(), splitId);
        }
    }

    private static final class Group {
        String title;
        @TabGroupColorId int color;
        boolean collapsed;
        int size;
        @Nullable Tab lastShownTab;

        Group(String title, @TabGroupColorId int color, boolean collapsed) {
            this.title = title;
            this.color = color;
            this.collapsed = collapsed;
        }
    }

    private final List<Entry> mEntries = new ArrayList<>();
    private final Map<TabGroupId, Group> mGroups = new LinkedHashMap<>();
    private final Map<SplitTabId, SplitTabData> mSplits = new LinkedHashMap<>();
    private int mPinnedCount;

    @Override
    public void destroy() {
        mEntries.clear();
        mGroups.clear();
        mSplits.clear();
        mPinnedCount = 0;
    }

    @Override
    public int moveTabRecursive(
            int currentIndex, int newIndex, @Nullable TabGroupId tabGroupId, boolean isPinned) {
        checkPlacement(tabGroupId, isPinned);
        Entry entry = mEntries.get(currentIndex);
        var splitId = entry.splitId;
        if (splitId != null) unsplit(splitId);

        int destination = getSafeIndex(currentIndex, newIndex, tabGroupId, isPinned, false);
        mEntries.remove(currentIndex);
        destination = adjustForSplit(destination);
        removeMembership(entry);
        entry.groupId = tabGroupId;
        entry.pinned = isPinned;
        addMembership(entry);
        mEntries.add(destination, entry);
        entry.publishProperties();
        return destination;
    }

    @Override
    public int addTabRecursive(
            Tab tab,
            int index,
            @Nullable TabGroupId tabGroupId,
            boolean isAttachingGroup,
            boolean isPinned) {
        checkPlacement(tabGroupId, isPinned);
        if (indexOf(tab) >= 0)
            throw new IllegalArgumentException("Tab is already in the collection");
        if (isAttachingGroup && (tabGroupId == null || tabGroupExists(tabGroupId))) {
            throw new IllegalArgumentException("Expected a detached tab group");
        }

        int destination = adjustForSplit(getSafeIndex(-1, index, tabGroupId, isPinned, false));
        Entry entry = new Entry(tab, tabGroupId, isPinned);
        mEntries.add(destination, entry);
        addMembership(entry);
        entry.publishProperties();
        return destination;
    }

    @Override
    public void removeTab(Tab tab) {
        int index = indexOf(tab);
        if (index < 0) throw new IllegalArgumentException("Tab is missing from the collection");
        Entry entry = mEntries.get(index);
        var splitId = entry.splitId;
        if (splitId != null) unsplit(splitId);
        mEntries.remove(index);
        removeMembership(entry);
        var group = mGroups.get(entry.groupId);
        if (group != null && group.lastShownTab == tab) group.lastShownTab = null;
    }

    @Override
    public void createTabGroup(
            TabGroupId tabGroupId,
            String title,
            @TabGroupColorId int colorId,
            boolean isCollapsed) {
        var existing = mGroups.get(tabGroupId);
        if (existing == null) {
            mGroups.put(tabGroupId, new Group(title, colorId, isCollapsed));
        } else if (existing.size > 0) {
            throw new IllegalArgumentException("Tab group is already attached");
        }
    }

    @Override
    public int moveTabGroupTo(TabGroupId tabGroupId, int newIndex) {
        int start = getGroupStart(tabGroupId);
        int size = requireGroup(tabGroupId).size;
        if (start < 0) throw new IllegalStateException("Cannot move a detached tab group");
        int destination = getSafeIndex(start, newIndex, tabGroupId, false, true);
        if (destination >= start + size - 1) destination -= size - 1;
        if (start == destination) return start;

        var groupEntries = mEntries.subList(start, start + size);
        var moved = List.copyOf(groupEntries);
        groupEntries.clear();
        destination = adjustForSplit(destination);
        mEntries.addAll(destination, moved);
        return destination;
    }

    @Override
    public List<Tab> getTabsInGroup(TabGroupId tabGroupId) {
        int start = getGroupStart(tabGroupId);
        if (start < 0) return List.of();
        int end = start + requireGroup(tabGroupId).size;
        List<Tab> tabs = new ArrayList<>(end - start);
        for (int index = start; index < end; index++) tabs.add(mEntries.get(index).tab);
        return tabs;
    }

    @Override
    public int getTabCountForGroup(TabGroupId tabGroupId) {
        var group = mGroups.get(tabGroupId);
        return group == null ? 0 : group.size;
    }

    @Override
    public boolean tabGroupExists(TabGroupId tabGroupId) {
        return getTabCountForGroup(tabGroupId) > 0;
    }

    @Override
    public int getIndividualTabAndGroupCount() {
        int count = mEntries.size();
        for (Group group : mGroups.values()) {
            if (group.size > 0) count -= group.size - 1;
        }
        for (SplitTabData split : mSplits.values()) count -= split.tabs.size() - 1;
        return count;
    }

    @Override
    public int getTabGroupCount() {
        int count = 0;
        for (Group group : mGroups.values()) {
            if (group.size > 0) count++;
        }
        return count;
    }

    @Override
    public int getIndexOfTabInGroup(Tab tab, TabGroupId tabGroupId) {
        int index = indexOf(tab);
        if (index < 0 || !tabGroupId.equals(mEntries.get(index).groupId)) return -1;
        return index - getGroupStart(tabGroupId);
    }

    @Override
    public void updateTabGroupVisualData(
            TabGroupId tabGroupId,
            @Nullable String title,
            @Nullable @TabGroupColorId Integer colorId,
            @Nullable Boolean isCollapsed) {
        Group group = requireGroup(tabGroupId);
        if (title != null) group.title = title;
        if (colorId != null) group.color = colorId;
        if (isCollapsed != null) group.collapsed = isCollapsed;
    }

    @Override
    public String getTabGroupTitle(TabGroupId tabGroupId) {
        var group = mGroups.get(tabGroupId);
        return group == null ? TabGroupTitleUtils.UNSET_TAB_GROUP_TITLE : group.title;
    }

    @Override
    public int getTabGroupColor(TabGroupId tabGroupId) {
        var group = mGroups.get(tabGroupId);
        return group == null ? TabGroupColorUtils.INVALID_COLOR_ID : group.color;
    }

    @Override
    public boolean getTabGroupCollapsed(TabGroupId tabGroupId) {
        var group = mGroups.get(tabGroupId);
        return group != null && group.collapsed;
    }

    @Override
    public boolean detachedTabGroupExists(TabGroupId tabGroupId) {
        var group = mGroups.get(tabGroupId);
        return group != null && group.size == 0;
    }

    @Override
    public void closeDetachedTabGroup(TabGroupId tabGroupId) {
        if (tabGroupExists(tabGroupId)) throw new IllegalStateException("Tab group is attached");
        mGroups.remove(tabGroupId);
    }

    @Override
    public List<Tab> getAllTabs() {
        List<Tab> tabs = new ArrayList<>(mEntries.size());
        for (Entry entry : mEntries) tabs.add(entry.tab);
        return tabs;
    }

    @Override
    public List<TabGroupId> getAllTabGroupIds() {
        List<TabGroupId> groups = new ArrayList<>();
        for (var group : mGroups.entrySet()) {
            if (group.getValue().size > 0) groups.add(group.getKey());
        }
        return groups;
    }

    @Override
    public List<Tab> getRepresentativeTabList() {
        List<Tab> representatives = new ArrayList<>();
        for (int index = 0; index < mEntries.size(); ) {
            Entry entry = mEntries.get(index);
            var group = mGroups.get(entry.groupId);
            if (group == null) {
                representatives.add(entry.tab);
                index++;
            } else {
                representatives.add(group.lastShownTab == null ? entry.tab : group.lastShownTab);
                index += group.size;
            }
        }
        return representatives;
    }

    @Override
    public void setLastShownTabForGroup(TabGroupId tabGroupId, @Nullable Tab tab) {
        requireGroup(tabGroupId).lastShownTab = tab;
    }

    @Override
    public @Nullable Tab getLastShownTabForGroup(TabGroupId tabGroupId) {
        return requireGroup(tabGroupId).lastShownTab;
    }

    @Override
    public int getIndexOfFirstNonPinnedTab() {
        return mPinnedCount;
    }

    @Override
    public void createSplit(SplitTabId splitTabId, List<Tab> tabs, SplitTabVisualData visualData) {
        if (tabs.size() != 2 || tabs.get(0) == tabs.get(1) || mSplits.containsKey(splitTabId)) {
            throw new IllegalArgumentException("Invalid split composition");
        }
        Entry first = requireSplitCandidate(tabs.get(0));
        Entry second = requireSplitCandidate(tabs.get(1));
        mEntries.remove(second);
        mEntries.add(mEntries.indexOf(first) + 1, second);
        first.splitId = splitTabId;
        second.splitId = splitTabId;
        mSplits.put(splitTabId, new SplitTabData(splitTabId, tabs, visualData));
        first.publishProperties();
        second.publishProperties();
    }

    @Override
    public List<Tab> unsplit(SplitTabId splitTabId) {
        var split = mSplits.remove(splitTabId);
        if (split == null) return List.of();
        for (Tab tab : split.tabs) mEntries.get(indexOf(tab)).splitId = null;
        for (Tab tab : split.tabs) mEntries.get(indexOf(tab)).publishProperties();
        return split.tabs;
    }

    @Override
    public @Nullable SplitTabData getSplitTabData(SplitTabId splitTabId) {
        return mSplits.get(splitTabId);
    }

    @Override
    public List<SplitTabId> listSplits() {
        return new ArrayList<>(mSplits.keySet());
    }

    private int indexOf(Tab tab) {
        for (int index = 0; index < mEntries.size(); index++) {
            if (mEntries.get(index).tab == tab) return index;
        }
        return -1;
    }

    private int getGroupStart(TabGroupId tabGroupId) {
        if (!tabGroupExists(tabGroupId)) return -1;
        for (int index = mPinnedCount; index < mEntries.size(); index++) {
            if (tabGroupId.equals(mEntries.get(index).groupId)) return index;
        }
        throw new IllegalStateException("Attached tab group is missing from the collection");
    }

    private void checkPlacement(@Nullable TabGroupId groupId, boolean pinned) {
        if (groupId == null) return;
        if (pinned) throw new IllegalArgumentException("Pinned tabs cannot be grouped");
        requireGroup(groupId);
    }

    private Group requireGroup(TabGroupId groupId) {
        var group = mGroups.get(groupId);
        if (group == null) throw new IllegalArgumentException("Unknown tab group");
        return group;
    }

    private Entry requireSplitCandidate(Tab tab) {
        int index = indexOf(tab);
        if (index < 0)
            throw new IllegalArgumentException("Split tab is missing from the collection");
        Entry entry = mEntries.get(index);
        if (entry.pinned || entry.groupId != null || entry.splitId != null) {
            throw new IllegalArgumentException("Tab belongs to another collection");
        }
        return entry;
    }

    private void addMembership(Entry entry) {
        if (entry.pinned) mPinnedCount++;
        var group = mGroups.get(entry.groupId);
        if (group != null) group.size++;
    }

    private void removeMembership(Entry entry) {
        if (entry.pinned) mPinnedCount--;
        var group = mGroups.get(entry.groupId);
        if (group != null) group.size--;
    }

    private int adjustForSplit(int index) {
        if (index == 0 || index == mEntries.size()) return index;
        var precedingSplit = mEntries.get(index - 1).splitId;
        return precedingSplit != null && precedingSplit.equals(mEntries.get(index).splitId)
                ? index + 1
                : index;
    }

    private int getSafeIndex(
            int currentIndex,
            int requestedIndex,
            @Nullable TabGroupId groupId,
            boolean pinned,
            boolean movingGroup) {
        int firstUnpinned = indexAfterRemoving(currentIndex, mPinnedCount);
        if (pinned) return MathUtils.clamp(requestedIndex, 0, firstUnpinned);

        int sizeAfterRemoving = indexAfterRemoving(currentIndex, mEntries.size());
        int index = MathUtils.clamp(requestedIndex, firstUnpinned, sizeAfterRemoving);
        if (!movingGroup && groupId != null && tabGroupExists(groupId)) {
            int start = getGroupStart(groupId);
            return MathUtils.clamp(
                    requestedIndex,
                    indexAfterRemoving(currentIndex, start),
                    indexAfterRemoving(currentIndex, start + getTabCountForGroup(groupId)));
        }
        if (index == firstUnpinned || index == sizeAfterRemoving) return index;

        var targetGroup = mEntries.get(index).groupId;
        if (targetGroup == null) return index;
        if (movingGroup && Objects.equals(groupId, targetGroup)) return currentIndex;
        int start = getGroupStart(targetGroup);
        int end = start + getTabCountForGroup(targetGroup);
        if (end - start == 1) return index;

        int distanceToStart = index - start;
        int distanceToEnd = end - 1 - index;
        boolean movingFromBeforeGroup = currentIndex >= 0 && currentIndex < start;
        boolean insertBefore =
                distanceToStart < distanceToEnd
                        || (distanceToStart == distanceToEnd && movingFromBeforeGroup);
        return indexAfterRemoving(currentIndex, insertBefore ? start : end);
    }

    private static int indexAfterRemoving(int currentIndex, int index) {
        return currentIndex >= 0 && currentIndex < index ? index - 1 : index;
    }
}

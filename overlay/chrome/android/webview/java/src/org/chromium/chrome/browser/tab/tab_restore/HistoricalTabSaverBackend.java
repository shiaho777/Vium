package org.chromium.chrome.browser.tab.tab_restore;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.recent_tabs.LocalRecentlyClosedTabStore;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabRestoreEntryId;
import org.chromium.chrome.browser.tabmodel.TabModel;

import java.util.ArrayList;
import java.util.List;

@NullMarked
final class HistoricalTabSaverBackend {
    private HistoricalTabSaverBackend() {}

    static boolean isRestorableTab(Tab tab) {
        return tab.getProfile().isLocalProfile();
    }

    static @TabRestoreEntryId int saveTab(TabModel tabModel, Tab tab) {
        var group = new LocalRecentlyClosedTabStore.TabGroup(null, null, 0, List.of(tab));
        return LocalRecentlyClosedTabStore.save(tabModel, List.of(group));
    }

    static @TabRestoreEntryId int saveEntries(
            TabModel tabModel, List<HistoricalEntry> entries) {
        List<LocalRecentlyClosedTabStore.TabGroup> groups = new ArrayList<>(entries.size());
        for (HistoricalEntry entry : entries) {
            groups.add(
                    new LocalRecentlyClosedTabStore.TabGroup(
                            entry.getTabGroupId(),
                            entry.getGroupTitle(),
                            entry.getGroupColor(),
                            entry.getTabs()));
        }
        return LocalRecentlyClosedTabStore.save(tabModel, groups);
    }
}

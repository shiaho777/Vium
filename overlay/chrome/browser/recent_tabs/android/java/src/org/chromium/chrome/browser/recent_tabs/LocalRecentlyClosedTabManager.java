package org.chromium.chrome.browser.recent_tabs;

import org.chromium.base.Token;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.recent_tabs.LocalRecentlyClosedTabStore.ClosedTab;
import org.chromium.chrome.browser.recent_tabs.LocalRecentlyClosedTabStore.Closure;
import org.chromium.chrome.browser.recent_tabs.LocalRecentlyClosedTabStore.Group;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabLaunchType;
import org.chromium.chrome.browser.tab.TabSelectionType;
import org.chromium.chrome.browser.tabmodel.TabModel;
import org.chromium.chrome.browser.tabmodel.TabModelSelector;
import org.chromium.chrome.browser.tabmodel.TabModelUtils;
import org.chromium.ui.mojom.WindowOpenDisposition;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@NullMarked
final class LocalRecentlyClosedTabManager implements RecentlyClosedTabManager {
    private final Profile mProfile;
    private final TabModelSelector mSelector;
    private final @Nullable LocalRecentlyClosedTabStore mStore;
    private @Nullable Runnable mUpdated;
    private boolean mDestroyed;

    LocalRecentlyClosedTabManager(Profile profile, TabModelSelector selector) {
        mProfile = profile;
        mSelector = selector;
        mStore = LocalRecentlyClosedTabStore.forProfile(profile);
    }

    @Override
    public void setEntriesUpdatedRunnable(@Nullable Runnable callback) {
        var store = availableStore();
        if (store == null) return;
        if (mUpdated != null) store.removeObserver(mUpdated);
        mUpdated = callback;
        if (callback != null) store.addObserver(callback);
    }

    @Override
    public List<RecentlyClosedEntry> getRecentlyClosedEntries(int maxEntryCount) {
        var store = availableStore();
        if (store == null || maxEntryCount <= 0) return List.of();
        List<RecentlyClosedEntry> result = new ArrayList<>();
        for (Closure closure : store.closures()) {
            if (result.size() == maxEntryCount) break;
            result.add(toEntry(closure));
        }
        return result;
    }

    @Override
    public boolean openRecentlyClosedTab(TabModel model, RecentlyClosedTab entry, int disposition) {
        var store = storeForModel(model);
        if (store == null) return false;
        if (disposition != WindowOpenDisposition.CURRENT_TAB
                && disposition != WindowOpenDisposition.NEW_FOREGROUND_TAB
                && disposition != WindowOpenDisposition.NEW_BACKGROUND_TAB) return false;
        model.commitAllTabClosures();
        for (Closure closure : store.closures()) {
            for (ClosedTab tab : closure.tabs()) {
                if (tab.sessionId() != entry.getSessionId()) continue;
                return restoreSingleTab(store, model, closure, tab, disposition);
            }
        }
        return false;
    }

    private boolean restoreSingleTab(
            LocalRecentlyClosedTabStore store,
            TabModel model,
            Closure closure,
            ClosedTab saved,
            int disposition) {
        if (!store.beginRestore(closure)) return false;
        boolean restored = false;
        try {
            if (disposition == WindowOpenDisposition.CURRENT_TAB) {
                Tab current = TabModelUtils.getCurrentTab(model);
                restored =
                        current != null
                                && current.replacePageFromSavedState(saved.page(), saved.url());
            } else {
                Tab tab = createTab(model, closure, saved, saved.index(), saved.pinned());
                restored = tab != null;
                if (tab != null && disposition == WindowOpenDisposition.NEW_FOREGROUND_TAB) {
                    model.setIndex(model.indexOf(tab), TabSelectionType.FROM_USER);
                }
            }
            return restored;
        } finally {
            store.finishRestore(closure, restored ? Set.of(saved.sessionId()) : Set.of());
        }
    }

    @Override
    public boolean openRecentlyClosedEntry(TabModel model, RecentlyClosedEntry entry) {
        if (entry instanceof RecentlyClosedTab tab) {
            return openRecentlyClosedTab(model, tab, WindowOpenDisposition.NEW_BACKGROUND_TAB);
        }
        var store = storeForModel(model);
        if (store == null || !(entry instanceof SessionRecentlyClosedEntry session)) return false;
        model.commitAllTabClosures();
        for (Closure closure : store.closures()) {
            if (closure.id() == session.getSessionId())
                return restoreClosure(store, model, closure);
        }
        return false;
    }

    @Override
    public void openMostRecentlyClosedEntry(TabModel model) {
        var store = storeForModel(model);
        if (store == null) return;
        model.commitAllTabClosures();
        var closures = store.closures();
        if (!closures.isEmpty()) restoreClosure(store, model, closures.get(0));
    }

    private boolean restoreClosure(
            LocalRecentlyClosedTabStore store, TabModel model, Closure closure) {
        if (!store.beginRestore(closure)) return false;
        Set<Integer> restoredIds = new HashSet<>();
        Map<Group, List<Tab>> restoredGroups = new LinkedHashMap<>();
        try {
            for (ClosedTab saved : closure.tabs()) {
                Tab tab = createTab(model, closure, saved, saved.index(), saved.pinned());
                if (tab == null) continue;
                restoredIds.add(saved.sessionId());
                Group group = saved.group();
                if (group != null) {
                    restoredGroups.computeIfAbsent(group, unused -> new ArrayList<>()).add(tab);
                }
            }
            for (var item : restoredGroups.entrySet()) {
                var group = item.getKey();
                RecentlyClosedTabManager.restoreTabGroup(
                        model, item.getValue(), group.title(), group.color());
            }
            return !restoredIds.isEmpty();
        } finally {
            store.finishRestore(closure, restoredIds);
        }
    }

    @Override
    public int[] restoreForUndo(
            TabModel model, int entryId, int[] tabIds, int[] indices, boolean[] pinned) {
        if (tabIds.length != indices.length || tabIds.length != pinned.length) {
            throw new IllegalArgumentException("Mismatched tab restore arrays");
        }
        var store = storeForModel(model);
        if (store == null) return new int[0];
        for (Closure closure : store.closures()) {
            if (closure.id() != entryId || !store.beginRestore(closure)) continue;
            int[] restored = new int[tabIds.length];
            Arrays.fill(restored, Tab.INVALID_TAB_ID);
            Set<Integer> restoredIds = new HashSet<>();
            Map<Integer, ClosedTab> savedByTabId = new LinkedHashMap<>();
            for (ClosedTab tab : closure.tabs()) savedByTabId.put(tab.originalId(), tab);
            try {
                for (int i = 0; i < tabIds.length; i++) {
                    ClosedTab saved = savedByTabId.remove(tabIds[i]);
                    if (saved == null) continue;
                    Tab tab = createTab(model, closure, saved, indices[i], pinned[i]);
                    if (tab != null) {
                        restored[i] = tab.getId();
                        restoredIds.add(saved.sessionId());
                    }
                }
                return restored;
            } finally {
                store.finishRestore(closure, restoredIds);
            }
        }
        return new int[0];
    }

    private @Nullable Tab createTab(
            TabModel model, Closure closure, ClosedTab saved, int index, boolean pinned) {
        int insertionIndex = index < 0 ? model.getCount() : Math.min(index, model.getCount());
        return model.getTabCreator()
                .createFrozenTab(
                        saved.toTabState(pinned, closure.timestamp()),
                        Tab.INVALID_TAB_ID,
                        insertionIndex,
                        TabLaunchType.FROM_RESTORE);
    }

    @Override
    public void clearRecentlyClosedEntries() {
        var store = availableStore();
        if (store != null) store.clearAll();
    }

    @Override
    public void clearLeastRecentlyUsedClosedEntries(int count) {
        var store = availableStore();
        if (store != null) store.clear(count);
    }

    @Override
    public void destroy() {
        if (mUpdated != null && mStore != null) mStore.removeObserver(mUpdated);
        mUpdated = null;
        mDestroyed = true;
    }

    private @Nullable LocalRecentlyClosedTabStore availableStore() {
        return mDestroyed || mProfile.shutdownStarted() ? null : mStore;
    }

    private @Nullable LocalRecentlyClosedTabStore storeForModel(TabModel model) {
        return model.getProfile() == mProfile
                        && !model.isOffTheRecord()
                        && model == mSelector.getModel(false)
                ? availableStore()
                : null;
    }

    private static RecentlyClosedEntry toEntry(Closure closure) {
        List<ClosedTab> tabs = closure.tabs();
        Group firstGroup = tabs.get(0).group();
        if (firstGroup == null && tabs.size() == 1) return tabs.get(0).toEntry(closure.timestamp());
        boolean singleGroup = firstGroup != null;
        for (ClosedTab child : tabs) {
            if (firstGroup == null || !firstGroup.equals(child.group())) {
                singleGroup = false;
                break;
            }
        }
        if (firstGroup != null && singleGroup) {
            var group =
                    new RecentlyClosedGroup(
                            closure.id(),
                            closure.timestamp(),
                            firstGroup.title(),
                            firstGroup.color());
            for (ClosedTab tab : tabs) group.getTabs().add(tab.toEntry(closure.timestamp()));
            return group;
        }
        var bulk = new RecentlyClosedBulkEvent(closure.id(), closure.timestamp());
        Map<Token, String> titles = bulk.getTabGroupIdToTitleMap();
        for (ClosedTab tab : tabs) {
            bulk.getTabs().add(tab.toEntry(closure.timestamp()));
            Group group = tab.group();
            if (group != null) titles.put(group.id(), group.title());
        }
        return bulk;
    }
}

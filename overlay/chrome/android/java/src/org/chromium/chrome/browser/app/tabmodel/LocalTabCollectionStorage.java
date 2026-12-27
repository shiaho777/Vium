package org.chromium.chrome.browser.app.tabmodel;

import org.chromium.base.Token;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.tab.ScopedStorageBatch;
import org.chromium.chrome.browser.tab.StorageLoadedData;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabCollectionStorage;
import org.chromium.chrome.browser.tab.TabGroupCollectionData;
import org.chromium.chrome.browser.tabmodel.TabClosingSource;
import org.chromium.chrome.browser.tabmodel.TabGroupObserver;
import org.chromium.chrome.browser.tabmodel.TabModel;
import org.chromium.chrome.browser.tabmodel.TabModelObserver;
import org.chromium.chrome.browser.tabpersistence.LocalTabSessionStorage;
import org.chromium.chrome.browser.tabpersistence.LocalTabSessionStorage.Layout;
import org.chromium.chrome.browser.tabpersistence.LocalTabSessionStorage.RestoredData;
import org.chromium.chrome.browser.tabpersistence.LocalTabSessionStorage.Slot;
import org.chromium.chrome.browser.tabpersistence.LocalTabSessionStorage.Split;
import org.chromium.components.split_tabs.SplitTabId;
import org.chromium.components.split_tabs.SplitTabVisualData;
import org.chromium.components.tab_groups.TabGroupId;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@NullMarked
final class LocalTabCollectionStorage
        implements TabCollectionStorage, TabModelObserver, TabGroupObserver {
    private final TabModel mModel;
    private final LocalTabSessionStorage mStorage;
    private final String mWindowTag;
    private final Set<Integer> mKnownIds = new HashSet<>();
    private final List<Runnable> mCallbacks = new ArrayList<>();
    private List<Split> mRestoredSplits = List.of();
    private boolean mTracking;
    private boolean mScheduled;
    private boolean mPrune;

    LocalTabCollectionStorage(TabModel model, LocalTabSessionStorage storage, String windowTag) {
        mModel = model;
        mStorage = storage;
        mWindowTag = windowTag;
    }

    @Override
    public void startRestore(StorageLoadedData data) {
        mKnownIds.clear();
        for (var saved : data.getLoadedTabStates()) mKnownIds.add(saved.tabId);
        mRestoredSplits = data instanceof RestoredData restored ? restored.getSplits() : List.of();
    }

    @Override
    public void startTracking() {
        if (mTracking) return;
        mTracking = true;
        restoreSplits(mModel, mRestoredSplits);
        mRestoredSplits = List.of();
        mModel.addObserver(this);
        mModel.addTabGroupObserver(this);
        if (!mCallbacks.isEmpty()) requestSnapshot(false);
    }

    static void restoreSplits(TabModel model, List<Split> splits) {
        for (Split split : splits) {
            Tab first = model.getTabById(split.firstTabId());
            Tab second = model.getTabById(split.secondTabId());
            if (first != null
                    && second != null
                    && first.getSplitTabId() == null
                    && second.getSplitTabId() == null) {
                model.createSplit(List.of(first, second), split.visualData());
            }
        }
    }

    void saveTab(Tab tab) {
        if (!tab.isInitialized()) return;
        mKnownIds.add(tab.getId());
        mStorage.saveTabData(mWindowTag, mModel.isOffTheRecord(), tab);
    }

    @Override
    public void saveStructureSnapshot(boolean clearUnusedNodes, Runnable callback) {
        mCallbacks.add(callback);
        requestSnapshot(clearUnusedNodes);
    }

    private void requestSnapshot(boolean prune) {
        mPrune |= prune;
        if (!mTracking || mScheduled) return;
        mScheduled = true;
        PostTask.postTask(TaskTraits.UI_DEFAULT, this::flushPendingStructureSnapshot);
    }

    @Override
    public void flushPendingStructureSnapshot() {
        if (!mTracking || !mScheduled) return;
        mScheduled = false;
        boolean prune = mPrune;
        mPrune = false;
        var callbacks = List.copyOf(mCallbacks);
        mCallbacks.clear();

        boolean privateModel = mModel.isOffTheRecord();
        var slots = new ArrayList<Slot>();
        var groups = new LinkedHashSet<Token>();
        var liveIds = new HashSet<Integer>();
        Tab active = mModel.getCurrentTabSupplier().get();

        try (ScopedStorageBatch ignored = mStorage.createBatch()) {
            for (Tab tab : mModel) {
                if (tab.isClosing() || tab.isDestroyed()) continue;
                int id = tab.getId();
                if (!mKnownIds.contains(id)) saveTab(tab);
                liveIds.add(id);
                var group = tab.getTabGroupId();
                slots.add(new Slot(id, tab.getIsPinned(), group));
                if (group != null) groups.add(group);
            }

            var groupData = new ArrayList<TabGroupCollectionData>();
            for (Token token : groups) {
                var id = TabGroupId.fromRawToken(token);
                groupData.add(
                        new TabGroupCollectionData(
                                token,
                                mModel.getTabGroupTitle(id),
                                mModel.getTabGroupColorWithFallback(id),
                                mModel.getTabGroupCollapsed(id)));
            }
            var splits = new ArrayList<Split>();
            for (SplitTabId splitId : mModel.listSplits()) {
                var data = mModel.getSplitTabData(splitId);
                if (data == null || data.tabs.size() != 2) continue;
                int firstId = data.tabs.get(0).getId();
                int secondId = data.tabs.get(1).getId();
                if (liveIds.contains(firstId) && liveIds.contains(secondId)) {
                    splits.add(new Split(firstId, secondId, data.visualData));
                }
            }
            mStorage.saveLayout(
                    mWindowTag,
                    privateModel,
                    new Layout(
                            active == null ? Tab.INVALID_TAB_ID : active.getId(),
                            slots,
                            groupData,
                            splits),
                    prune,
                    () -> callbacks.forEach(Runnable::run));
        }
        mKnownIds.retainAll(liveIds);
    }

    @Override
    public void cancelRestore() {
        mPrune = false;
        mScheduled = false;
        mRestoredSplits = List.of();
        var callbacks = List.copyOf(mCallbacks);
        mCallbacks.clear();
        callbacks.forEach(Runnable::run);
    }

    @Override
    public void destroy() {
        if (mTracking) {
            mModel.removeObserver(this);
            mModel.removeTabGroupObserver(this);
            mTracking = false;
        }
        cancelRestore();
        mKnownIds.clear();
    }

    @Override
    public void didAddTab(Tab tab, int type, int creationState, boolean selected) {
        requestSnapshot(false);
    }

    @Override
    public void didMoveTab(Tab tab, int newIndex, int oldIndex) {
        requestSnapshot(false);
    }

    @Override
    public void didChangePinState(Tab tab) {
        requestSnapshot(false);
    }

    @Override
    public void tabRemoved(Tab tab) {
        requestSnapshot(true);
    }

    @Override
    public void didRemoveTabForClosure(Tab tab) {
        requestSnapshot(false);
    }

    @Override
    public void onFinishingTabClosure(Tab tab, @TabClosingSource int source) {
        requestSnapshot(true);
    }

    @Override
    public void onTabCloseUndone(List<Tab> reopened, boolean isAllTabs) {
        requestSnapshot(false);
    }

    @Override
    public void didMergeTabToGroup(Tab tab, boolean destination) {
        requestSnapshot(false);
    }

    @Override
    public void didMoveTabOutOfGroup(Tab tab, Token oldGroup) {
        requestSnapshot(false);
    }

    @Override
    public void didMoveWithinGroup(Tab tab, int oldIndex, int newIndex) {
        requestSnapshot(false);
    }

    @Override
    public void onTabGroupMoved(Token group, int oldIndex, int newIndex) {
        requestSnapshot(false);
    }

    @Override
    public void onSplitTabAdded(SplitTabId split, List<Tab> tabs, SplitTabVisualData visualData) {
        requestSnapshot(false);
    }

    @Override
    public void onSplitTabRemoved(SplitTabId split, List<Tab> tabs) {
        requestSnapshot(false);
    }
}

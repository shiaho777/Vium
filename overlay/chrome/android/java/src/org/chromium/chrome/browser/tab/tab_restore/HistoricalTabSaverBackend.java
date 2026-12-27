package org.chromium.chrome.browser.tab.tab_restore;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.Token;
import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabRestoreEntryId;
import org.chromium.chrome.browser.tab.WebContentsState;
import org.chromium.chrome.browser.tabmodel.TabModel;
import org.chromium.url.GURL;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

@JNINamespace("historical_tab_saver")
@NullMarked
final class HistoricalTabSaverBackend {
    private HistoricalTabSaverBackend() {}

    static boolean isRestorableTab(Tab tab) {
        GURL committedUrlOrFrozenUrl;
        if (tab.getWebContents() != null) {
            committedUrlOrFrozenUrl = tab.getWebContents().getLastCommittedUrl();
        } else {
            if (tab.getFrozenPageState() == null) return false;

            committedUrlOrFrozenUrl = tab.getUrl();
        }

        return committedUrlOrFrozenUrl != null
                && committedUrlOrFrozenUrl.isValid()
                && !committedUrlOrFrozenUrl.isEmpty();
    }

    static @TabRestoreEntryId int saveTab(TabModel tabModel, Tab tab) {
        // Index will be available for non-undoable closures as the tab is removed from the model
        // after. Undoable closures are removed from the model earlier so the index will be -1.
        int index = tabModel.indexOf(tab);
        WebContentsState state = getWebContentsState(tab);
        return HistoricalTabSaverBackendJni.get()
                .createHistoricalTab(tab, index, state.buffer(), state.version());
    }

    static @TabRestoreEntryId int saveEntries(
            TabModel tabModel, List<HistoricalEntry> validEntries) {
        int totalTabs = 0;
        int groupCount = 0;
        for (HistoricalEntry entry : validEntries) {
            totalTabs += entry.getTabs().size();
            if (!entry.isSingleTab()) {
                groupCount++;
            }
        }

        // All tabs to be saved - one entry per tab.
        List<Tab> allTabs = new ArrayList<>(totalTabs);
        // Group IDs corresponding to each element of allTabs.
        List<Token> perTabTabGroupId = new ArrayList<>(totalTabs);

        // Distinct group IDs that will be saved - one per group.
        List<Token> tabGroupIds = new ArrayList<>(groupCount);
        List<String> savedTabGroupIds = new ArrayList<>(groupCount);
        // Titles corresponding to each element in tabGroupIds.
        List<String> groupTitles = new ArrayList<>(groupCount);
        // Colors corresponding to each element in tabGroupIds.
        int[] groupColors = new int[groupCount];

        // Byte buffer associated with WebContentsState per tab by index.
        List<ByteBuffer> byteBuffers = new ArrayList<>(totalTabs);
        // Saved state version of WebContentsState per tab by index.
        int[] savedStateVersions = new int[totalTabs];

        int tabIndex = 0;
        int groupIndex = 0;
        for (HistoricalEntry entry : validEntries) {
            if (entry.isSingleTab()) {
                Tab firstTab = entry.getTabs().get(0);
                WebContentsState tabWebContentsState = getWebContentsState(firstTab);
                allTabs.add(firstTab);
                perTabTabGroupId.add(null);
                byteBuffers.add(tabWebContentsState.buffer());
                savedStateVersions[tabIndex++] = tabWebContentsState.version();
                continue;
            }

            Token tabGroupId = entry.getTabGroupId();
            assert tabGroupId != null;
            tabGroupIds.add(tabGroupId);
            // TODO(b/336589861): Callers pass no sync id today. Only deleted groups reach here
            // (HistoricalTabModelObserver skips hidden and collaboration groups), and their
            // saved group is already removed, so an id would be stale. Populate this together
            // with a restore that reconnects to the saved group if that filter is lifted.
            String syncId = entry.getSavedTabGroupSyncId();
            savedTabGroupIds.add(syncId == null ? "" : syncId);
            groupTitles.add(entry.getGroupTitle() == null ? "" : entry.getGroupTitle());
            groupColors[groupIndex++] = entry.getGroupColor();
            for (Tab tab : entry.getTabs()) {
                WebContentsState tabWebContentsState = getWebContentsState(tab);
                allTabs.add(tab);
                perTabTabGroupId.add(tabGroupId);
                byteBuffers.add(tabWebContentsState.buffer());
                savedStateVersions[tabIndex++] = tabWebContentsState.version();
            }
        }

        if (validEntries.size() == 1) {
            return HistoricalTabSaverBackendJni.get()
                    .createHistoricalGroup(
                            tabModel,
                            tabGroupIds.get(0),
                            savedTabGroupIds.get(0),
                            groupTitles.get(0),
                            groupColors[0],
                            allTabs,
                            byteBuffers,
                            savedStateVersions);
        }

        return HistoricalTabSaverBackendJni.get()
                .createHistoricalBulkClosure(
                        tabModel,
                        tabGroupIds,
                        savedTabGroupIds,
                        groupTitles,
                        groupColors,
                        perTabTabGroupId,
                        allTabs,
                        byteBuffers,
                        savedStateVersions);
    }

    private static WebContentsState getWebContentsState(Tab tab) {
        WebContentsState tempState = WebContentsState.getTempWebContentsState();
        // If WebContents exists, on the native side during frozen tab restoration the same check
        // will be made and return the contents immediately, skipping the logic that requires
        // restoring from the WebContentsState. This tempState acts as an empty object placeholder.
        if (tab.getWebContents() != null) return tempState;

        return tab.getFrozenPageState() instanceof WebContentsState state ? state : tempState;
    }

    @NativeMethods
    interface Natives {
        @TabRestoreEntryId
        int createHistoricalTab(
                @JniType("TabAndroid*") Tab tab,
                int index,
                ByteBuffer state,
                int savedStateVersion);

        @TabRestoreEntryId
        int createHistoricalGroup(
                @JniType("TabModel*") TabModel model,
                @JniType("base::Token") Token token,
                @JniType("std::u16string") String savedTabGroupId,
                @JniType("std::u16string") String title,
                int color,
                @JniType("std::vector<TabAndroid*>") List<Tab> tabs,
                @JniType("std::vector<base::android::ScopedJavaLocalRef<jobject>>")
                        List<ByteBuffer> byteBuffers,
                @JniType("std::vector<int32_t>") int[] savedStateVersions);

        @TabRestoreEntryId
        int createHistoricalBulkClosure(
                @JniType("TabModel*") TabModel model,
                @JniType("std::vector<std::optional<base::Token>>") List<Token> tabGroupIds,
                @JniType("std::vector<std::u16string>") List<String> savedTabGroupIds,
                @JniType("std::vector<std::u16string>") List<String> titles,
                @JniType("std::vector<int>") int[] colors,
                @JniType("std::vector<std::optional<base::Token>>") List<Token> perTabTabGroupId,
                @JniType("std::vector<TabAndroid*>") List<Tab> tabs,
                @JniType("std::vector<base::android::ScopedJavaLocalRef<jobject>>")
                        List<ByteBuffer> byteBuffers,
                @JniType("std::vector<int32_t>") int[] savedStateVersions);
    }
}

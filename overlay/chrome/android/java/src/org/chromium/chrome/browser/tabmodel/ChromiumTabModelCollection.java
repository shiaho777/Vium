package org.chromium.chrome.browser.tabmodel;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniPtr;
import org.jni_zero.JniRawPtr;
import org.jni_zero.JniType;
import org.jni_zero.JniTypeToken;
import org.jni_zero.JniUniquePtr;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.components.split_tabs.SplitTabId;
import org.chromium.components.split_tabs.SplitTabVisualData;
import org.chromium.components.tab_groups.TabGroupColorId;
import org.chromium.components.tab_groups.TabGroupId;
import org.chromium.components.tabs.TabStripCollection;

import java.util.List;

@NullMarked
@JNINamespace("tabs")
final class ChromiumTabModelCollection implements ChromiumTabModelCollections.NativeCollection {
    @JniType("tabs::TabCollectionTabModelImpl")
    interface NativeTabCollectionTabModelImpl extends JniTypeToken {}

    private final JniUniquePtr<NativeTabCollectionTabModelImpl> mNativeCollection;
    private final @Nullable JniRawPtr<TabStripCollection> mTabStripCollection;

    ChromiumTabModelCollection(Profile profile) {
        mNativeCollection = ChromiumTabModelCollectionJni.get().init(profile);
        try {
            mTabStripCollection =
                    ChromiumTabModelCollectionJni.get().getTabStripCollection(mNativeCollection);
        } catch (RuntimeException | Error failure) {
            mNativeCollection.destroy();
            throw failure;
        }
    }

    @Override
    public @Nullable JniPtr<TabStripCollection> getTabStripCollection() {
        return mTabStripCollection;
    }

    @Override
    public void destroy() {
        if (mTabStripCollection != null) mTabStripCollection.release();
        mNativeCollection.destroy();
    }

    @Override
    public int moveTabRecursive(
            int currentIndex, int newIndex, @Nullable TabGroupId tabGroupId, boolean isPinned) {
        return ChromiumTabModelCollectionJni.get()
                .moveTabRecursive(mNativeCollection, currentIndex, newIndex, tabGroupId, isPinned);
    }

    @Override
    public int addTabRecursive(
            Tab tab,
            int index,
            @Nullable TabGroupId tabGroupId,
            boolean isAttachingGroup,
            boolean isPinned) {
        return ChromiumTabModelCollectionJni.get()
                .addTabRecursive(
                        mNativeCollection, tab, index, tabGroupId, isAttachingGroup, isPinned);
    }

    @Override
    public void removeTab(Tab tab) {
        ChromiumTabModelCollectionJni.get().removeTab(mNativeCollection, tab);
    }

    @Override
    public void createTabGroup(
            TabGroupId tabGroupId,
            String title,
            @TabGroupColorId int colorId,
            boolean isCollapsed) {
        ChromiumTabModelCollectionJni.get()
                .createTabGroup(mNativeCollection, tabGroupId, title, colorId, isCollapsed);
    }

    @Override
    public int moveTabGroupTo(TabGroupId tabGroupId, int newIndex) {
        return ChromiumTabModelCollectionJni.get()
                .moveTabGroupTo(mNativeCollection, tabGroupId, newIndex);
    }

    @Override
    public List<Tab> getTabsInGroup(TabGroupId tabGroupId) {
        return ChromiumTabModelCollectionJni.get().getTabsInGroup(mNativeCollection, tabGroupId);
    }

    @Override
    public int getTabCountForGroup(TabGroupId tabGroupId) {
        return ChromiumTabModelCollectionJni.get()
                .getTabCountForGroup(mNativeCollection, tabGroupId);
    }

    @Override
    public boolean tabGroupExists(TabGroupId tabGroupId) {
        return ChromiumTabModelCollectionJni.get().tabGroupExists(mNativeCollection, tabGroupId);
    }

    @Override
    public int getIndividualTabAndGroupCount() {
        return ChromiumTabModelCollectionJni.get().getIndividualTabAndGroupCount(mNativeCollection);
    }

    @Override
    public int getTabGroupCount() {
        return ChromiumTabModelCollectionJni.get().getTabGroupCount(mNativeCollection);
    }

    @Override
    public int getIndexOfTabInGroup(Tab tab, TabGroupId tabGroupId) {
        return ChromiumTabModelCollectionJni.get()
                .getIndexOfTabInGroup(mNativeCollection, tab, tabGroupId);
    }

    @Override
    public void updateTabGroupVisualData(
            TabGroupId tabGroupId,
            @Nullable String title,
            @Nullable @TabGroupColorId Integer colorId,
            @Nullable Boolean isCollapsed) {
        ChromiumTabModelCollectionJni.get()
                .updateTabGroupVisualData(
                        mNativeCollection, tabGroupId, title, colorId, isCollapsed);
    }

    @Override
    public String getTabGroupTitle(TabGroupId tabGroupId) {
        return ChromiumTabModelCollectionJni.get().getTabGroupTitle(mNativeCollection, tabGroupId);
    }

    @Override
    public int getTabGroupColor(TabGroupId tabGroupId) {
        return ChromiumTabModelCollectionJni.get().getTabGroupColor(mNativeCollection, tabGroupId);
    }

    @Override
    public boolean getTabGroupCollapsed(TabGroupId tabGroupId) {
        return ChromiumTabModelCollectionJni.get()
                .getTabGroupCollapsed(mNativeCollection, tabGroupId);
    }

    @Override
    public boolean detachedTabGroupExists(TabGroupId tabGroupId) {
        return ChromiumTabModelCollectionJni.get()
                .detachedTabGroupExists(mNativeCollection, tabGroupId);
    }

    @Override
    public void closeDetachedTabGroup(TabGroupId tabGroupId) {
        ChromiumTabModelCollectionJni.get().closeDetachedTabGroup(mNativeCollection, tabGroupId);
    }

    @Override
    public @Nullable List<Tab> getAllTabs() {
        return ChromiumTabModelCollectionJni.get().getAllTabs(mNativeCollection);
    }

    @Override
    public List<TabGroupId> getAllTabGroupIds() {
        return ChromiumTabModelCollectionJni.get().getAllTabGroupIds(mNativeCollection);
    }

    @Override
    public List<Tab> getRepresentativeTabList() {
        return ChromiumTabModelCollectionJni.get().getRepresentativeTabList(mNativeCollection);
    }

    @Override
    public void setLastShownTabForGroup(TabGroupId tabGroupId, @Nullable Tab tab) {
        ChromiumTabModelCollectionJni.get()
                .setLastShownTabForGroup(mNativeCollection, tabGroupId, tab);
    }

    @Override
    public @Nullable Tab getLastShownTabForGroup(TabGroupId tabGroupId) {
        return ChromiumTabModelCollectionJni.get()
                .getLastShownTabForGroup(mNativeCollection, tabGroupId);
    }

    @Override
    public int getIndexOfFirstNonPinnedTab() {
        return ChromiumTabModelCollectionJni.get().getIndexOfFirstNonPinnedTab(mNativeCollection);
    }

    @Override
    public void createSplit(SplitTabId splitTabId, List<Tab> tabs, SplitTabVisualData visualData) {
        ChromiumTabModelCollectionJni.get()
                .createSplit(mNativeCollection, splitTabId, tabs, visualData);
    }

    @Override
    public List<Tab> unsplit(SplitTabId splitTabId) {
        return ChromiumTabModelCollectionJni.get().unsplit(mNativeCollection, splitTabId);
    }

    @Override
    public @Nullable SplitTabData getSplitTabData(SplitTabId splitTabId) {
        return ChromiumTabModelCollectionJni.get().getSplitTabData(mNativeCollection, splitTabId);
    }

    @Override
    public List<SplitTabId> listSplits() {
        return ChromiumTabModelCollectionJni.get().listSplits(mNativeCollection);
    }

    @NativeMethods
    interface Natives {
        JniUniquePtr<NativeTabCollectionTabModelImpl> init(@JniType("Profile*") Profile profile);

        int moveTabRecursive(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                int currentIndex,
                int newIndex,
                @JniType("std::optional<tab_groups::TabGroupId>") @Nullable TabGroupId tabGroupId,
                boolean isPinned);

        int addTabRecursive(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("TabAndroid*") Tab tab,
                int index,
                @JniType("std::optional<tab_groups::TabGroupId>") @Nullable TabGroupId tabGroupId,
                boolean isAttachingGroup,
                boolean isPinned);

        void removeTab(
                JniPtr<NativeTabCollectionTabModelImpl> self, @JniType("TabAndroid*") Tab tab);

        void createTabGroup(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId,
                @JniType("std::u16string") String title,
                @TabGroupColorId int colorId,
                boolean isCollapsed);

        int moveTabGroupTo(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId,
                int newIndex);

        @JniType("std::vector<TabAndroid*>")
        List<Tab> getTabsInGroup(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId);

        int getTabCountForGroup(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId);

        boolean tabGroupExists(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId);

        int getIndividualTabAndGroupCount(JniPtr<NativeTabCollectionTabModelImpl> self);

        int getTabGroupCount(JniPtr<NativeTabCollectionTabModelImpl> self);

        int getIndexOfTabInGroup(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("TabAndroid*") Tab tab,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId);

        void updateTabGroupVisualData(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId,
                @JniType("std::optional<std::u16string>") @Nullable String title,
                @JniType("std::optional<int>") @Nullable @TabGroupColorId Integer colorId,
                @JniType("std::optional<bool>") @Nullable Boolean isCollapsed);

        @JniType("std::u16string")
        String getTabGroupTitle(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId);

        int getTabGroupColor(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId);

        boolean getTabGroupCollapsed(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId);

        boolean detachedTabGroupExists(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId);

        void closeDetachedTabGroup(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId);

        @JniType("std::vector<TabAndroid*>")
        List<Tab> getAllTabs(JniPtr<NativeTabCollectionTabModelImpl> self);

        @JniType("std::vector<tab_groups::TabGroupId>")
        List<TabGroupId> getAllTabGroupIds(JniPtr<NativeTabCollectionTabModelImpl> self);

        @JniType("std::vector<TabAndroid*>")
        List<Tab> getRepresentativeTabList(JniPtr<NativeTabCollectionTabModelImpl> self);

        void setLastShownTabForGroup(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId,
                @JniType("TabAndroid*") @Nullable Tab tab);

        @JniType("TabAndroid*")
        @Nullable Tab getLastShownTabForGroup(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("tab_groups::TabGroupId") TabGroupId tabGroupId);

        int getIndexOfFirstNonPinnedTab(JniPtr<NativeTabCollectionTabModelImpl> self);

        JniRawPtr<TabStripCollection> getTabStripCollection(
                JniPtr<NativeTabCollectionTabModelImpl> self);

        void createSplit(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("split_tabs::SplitTabId") SplitTabId splitTabId,
                @JniType("std::vector<tabs::TabInterface*>") List<Tab> tabs,
                @JniType("split_tabs::SplitTabVisualData") SplitTabVisualData visualData);

        @JniType("std::vector<TabAndroid*>")
        List<Tab> unsplit(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("split_tabs::SplitTabId") SplitTabId splitTabId);

        @Nullable SplitTabData getSplitTabData(
                JniPtr<NativeTabCollectionTabModelImpl> self,
                @JniType("split_tabs::SplitTabId") SplitTabId splitTabId);

        @JniType("std::set<split_tabs::SplitTabId>")
        List<SplitTabId> listSplits(JniPtr<NativeTabCollectionTabModelImpl> self);
    }
}

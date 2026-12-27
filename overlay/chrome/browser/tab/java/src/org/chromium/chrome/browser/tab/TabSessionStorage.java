package org.chromium.chrome.browser.tab;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;

import java.util.List;

@NullMarked
public interface TabSessionStorage {
    void boostPriority();

    void saveTabData(Tab tab);

    void saveTabData(String windowTag, boolean isOffTheRecord, Tab tab);

    void loadAllData(String windowTag, boolean isOffTheRecord, Callback<StorageLoadedData> callback);

    void countTabsForWindow(String windowTag, boolean isOffTheRecord, Callback<Integer> callback);

    void clearState();

    void clearWindow(String windowTag);

    void clearAllWindowsExcept(List<String> windowTags);

    void clearModel(String windowTag, boolean isOffTheRecord);

    ScopedStorageBatch createBatch();

    void setKey(String windowTag, byte[] key);

    void removeKey(String windowTag);

    byte[] generateKey(String windowTag);
}

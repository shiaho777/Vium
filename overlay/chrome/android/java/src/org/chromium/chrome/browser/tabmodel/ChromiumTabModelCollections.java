package org.chromium.chrome.browser.tabmodel;

import org.jni_zero.JniPtr;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.components.tabs.TabStripCollection;

import java.util.List;
import java.util.Objects;

@NullMarked
public final class ChromiumTabModelCollections {
    interface NativeCollection extends TabModelCollection {
        @Nullable JniPtr<TabStripCollection> getTabStripCollection();
    }

    private ChromiumTabModelCollections() {}

    public static @Nullable JniPtr<TabStripCollection> getCollection(TabModel model) {
        if (model instanceof IncognitoTabModelImpl incognitoModel) {
            model = incognitoModel.getDelegateModel();
        }
        if (model instanceof TabModelJniBridge chromiumModel) {
            return chromiumModel.getTabStripCollection();
        }
        return null;
    }

    public static @Nullable TabModel findModel(
            List<TabModel> models, JniPtr<TabStripCollection> collection) {
        for (TabModel model : models) {
            if (Objects.equals(getCollection(model), collection)) return model;
        }
        return null;
    }
}

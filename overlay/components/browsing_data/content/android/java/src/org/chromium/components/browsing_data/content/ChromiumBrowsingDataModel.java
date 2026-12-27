package org.chromium.components.browsing_data.content;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(BrowsingDataModel.NativeBindings.class)
public final class ChromiumBrowsingDataModel implements BrowsingDataModel.NativeBindings {
    @Override
    public BrowsingDataModel.Natives get() {
        return BrowsingDataModelJni.get();
    }
}

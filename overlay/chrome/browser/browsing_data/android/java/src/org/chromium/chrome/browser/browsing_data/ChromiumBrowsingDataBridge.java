package org.chromium.chrome.browser.browsing_data;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(BrowsingDataBridge.NativeBindings.class)
public final class ChromiumBrowsingDataBridge implements BrowsingDataBridge.NativeBindings {
    @Override
    public BrowsingDataBridge.Natives get() {
        return BrowsingDataBridgeJni.get();
    }
}

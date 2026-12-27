package org.chromium.chrome.browser.history;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(BrowsingHistoryBridge.ChromiumBindings.class)
public final class ChromiumBrowsingHistoryBindings implements BrowsingHistoryBridge.ChromiumBindings {
    @Override
    public BrowsingHistoryBridge.Natives get() {
        return BrowsingHistoryBridgeJni.get();
    }
}

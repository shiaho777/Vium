package org.chromium.chrome.browser.safe_browsing;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(SafeBrowsingBridge.NativeBindings.class)
public final class ChromiumSafeBrowsingBridge implements SafeBrowsingBridge.NativeBindings {
    @Override
    public SafeBrowsingBridge.Natives get() {
        return SafeBrowsingBridgeJni.get();
    }
}

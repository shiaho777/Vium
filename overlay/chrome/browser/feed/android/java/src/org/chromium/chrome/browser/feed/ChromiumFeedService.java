package org.chromium.chrome.browser.feed;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(FeedServiceBridge.NativeBindings.class)
public final class ChromiumFeedService implements FeedServiceBridge.NativeBindings {
    @Override
    public FeedServiceBridge.Natives get() {
        return FeedServiceBridgeJni.get();
    }
}

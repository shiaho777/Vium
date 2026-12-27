package org.chromium.chrome.browser.tabmodel;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;

@NullMarked
@ServiceImpl(TabModelJniBridge.NativeBindings.class)
public final class ChromiumTabModelNativeBindings implements TabModelJniBridge.NativeBindings {
    @Override
    public TabModelJniBridge.Natives get() {
        return TabModelJniBridgeJni.get();
    }

    @Override
    public TabModelCollection createCollection(Profile profile) {
        return new ChromiumTabModelCollection(profile);
    }
}

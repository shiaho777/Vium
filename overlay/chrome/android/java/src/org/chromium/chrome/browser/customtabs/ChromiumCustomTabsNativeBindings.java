package org.chromium.chrome.browser.customtabs;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(CustomTabsConnection.NativeBindings.class)
public final class ChromiumCustomTabsNativeBindings implements CustomTabsConnection.NativeBindings {
    @Override
    public CustomTabsConnection.Natives get() {
        return CustomTabsConnectionJni.get();
    }
}

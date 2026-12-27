package org.chromium.chrome.browser.renderer_host;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ChromeNavigationUiData.NativeBindings.class)
public final class ChromiumNavigationUiDataBindings implements ChromeNavigationUiData.NativeBindings {
    @Override
    public ChromeNavigationUiData.Natives get() {
        return ChromeNavigationUiDataJni.get();
    }
}

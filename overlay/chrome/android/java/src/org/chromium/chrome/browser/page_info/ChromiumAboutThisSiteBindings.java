package org.chromium.chrome.browser.page_info;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(PageInfoAboutThisSiteController.NativeBindings.class)
public final class ChromiumAboutThisSiteBindings implements PageInfoAboutThisSiteController.NativeBindings {
    @Override
    public PageInfoAboutThisSiteController.Natives get() {
        return PageInfoAboutThisSiteControllerJni.get();
    }
}

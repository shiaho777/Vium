package org.chromium.chrome.browser.tab;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.components.find_in_page.FindInPageBridge;
import org.chromium.components.find_in_page.FindSession;
import org.chromium.content_public.browser.WebContents;

@NullMarked
@ServiceImpl(TabNativeBridge.Backend.class)
public final class ChromiumTabNativeBridge implements TabNativeBridge.Backend {
    @Override
    public TabImpl.Natives tab() {
        return TabImplJni.get();
    }

    @Override
    public TabBrowserControlsConstraintsHelper.Natives browserControls() {
        return TabBrowserControlsConstraintsHelperJni.get();
    }

    @Override
    public TabWebContentsDelegateAndroidImpl.Natives webContentsDelegate() {
        return TabWebContentsDelegateAndroidImplJni.get();
    }

    @Override
    public void finishReparenting(WebContents contents) {
        ChromiumPageSessionJni.get().finishReparenting(contents);
    }

    @Override
    public FindSession openFindSession(WebContents contents) {
        return new FindInPageBridge(contents);
    }
}

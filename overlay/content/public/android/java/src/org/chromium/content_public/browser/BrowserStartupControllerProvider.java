package org.chromium.content_public.browser;

import org.chromium.build.annotations.NullMarked;
import org.chromium.content.browser.BrowserStartupControllerImpl;

@NullMarked
final class BrowserStartupControllerProvider {
    private BrowserStartupControllerProvider() {}

    static BrowserStartupController getInstance() {
        return BrowserStartupControllerImpl.getInstance();
    }
}

package org.chromium.chrome.browser.tab;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.engine.DeferredNavigation;
import org.chromium.content_public.browser.LoadUrlParams;

@NullMarked
record ChromiumDeferredNavigation(LoadUrlParams params) implements DeferredNavigation {
    @Override
    public String url() {
        return params.getUrl();
    }

    @Override
    public void discard() {
        params.destroyAdditionalNavigationParams();
    }
}

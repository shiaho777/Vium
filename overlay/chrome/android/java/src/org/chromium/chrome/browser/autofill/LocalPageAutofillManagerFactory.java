package org.chromium.chrome.browser.autofill;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PageAutofillDelegate;
import org.chromium.chrome.browser.tab.Tab;

@NullMarked
public interface LocalPageAutofillManagerFactory {
    PageAutofillDelegate create(Tab tab);

    static @Nullable PageAutofillDelegate createForTab(Tab tab) {
        if (tab.isOffTheRecord() || !tab.getProfile().isLocalProfile()) return null;
        var factory = ServiceLoaderUtil.maybeCreate(LocalPageAutofillManagerFactory.class);
        return factory == null ? null : factory.create(tab);
    }
}

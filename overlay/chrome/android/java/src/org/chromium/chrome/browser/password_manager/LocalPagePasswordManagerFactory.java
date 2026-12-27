package org.chromium.chrome.browser.password_manager;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PageCredentialDelegate;
import org.chromium.chrome.browser.tab.Tab;

@NullMarked
public interface LocalPagePasswordManagerFactory {
    PageCredentialDelegate create(Tab tab);

    static @Nullable PageCredentialDelegate createForTab(Tab tab) {
        if (tab.isOffTheRecord() || !tab.getProfile().isLocalProfile()) return null;
        var factory = ServiceLoaderUtil.maybeCreate(LocalPagePasswordManagerFactory.class);
        return factory == null ? null : factory.create(tab);
    }
}

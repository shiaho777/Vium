package org.chromium.chrome.browser.cookies;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(CookiesFetcher.NativeBindings.class)
public final class ChromiumCookiePersistence implements CookiesFetcher.NativeBindings {
    @Override
    public CookiesFetcher.Natives get() {
        return CookiesFetcherJni.get();
    }
}

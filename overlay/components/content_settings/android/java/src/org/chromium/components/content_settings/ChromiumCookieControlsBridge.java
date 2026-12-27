package org.chromium.components.content_settings;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(CookieControlsBridge.NativeBindings.class)
public final class ChromiumCookieControlsBridge implements CookieControlsBridge.NativeBindings {
    @Override
    public CookieControlsBridge.Natives get() {
        return CookieControlsBridgeJni.get();
    }
}

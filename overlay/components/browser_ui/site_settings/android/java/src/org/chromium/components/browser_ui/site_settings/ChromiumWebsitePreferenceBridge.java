package org.chromium.components.browser_ui.site_settings;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(WebsitePreferenceBridge.NativeBindings.class)
public final class ChromiumWebsitePreferenceBridge implements WebsitePreferenceBridge.NativeBindings {
    @Override
    public WebsitePreferenceBridge.Natives get() {
        return WebsitePreferenceBridgeJni.get();
    }
}

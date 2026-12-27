package org.chromium.chrome.browser.site_settings;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ChromeSiteSettingsDelegate.FileEditingBindings.class)
public final class ChromiumFileEditingBindings implements ChromeSiteSettingsDelegate.FileEditingBindings {
    @Override
    public ChromeSiteSettingsDelegate.Natives get() {
        return ChromeSiteSettingsDelegateJni.get();
    }
}

package org.chromium.chrome.browser.privacy.settings;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(PrivacyPreferencesManagerImpl.NativeBindings.class)
public final class ChromiumPrivacyPreferenceBindings
        implements PrivacyPreferencesManagerImpl.NativeBindings {
    @Override
    public PrivacyPreferencesManagerImpl.Natives get() {
        return PrivacyPreferencesManagerImplJni.get();
    }
}

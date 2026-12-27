package org.chromium.chrome.browser.glic;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;

@NullMarked
@ServiceImpl(GlicKeyedServiceFactory.NativeBindings.class)
public final class ChromiumGlicKeyedService implements GlicKeyedServiceFactory.NativeBindings {
    @Override
    public @Nullable GlicKeyedService getForProfile(Profile profile) {
        return GlicKeyedServiceFactoryJni.get().getForProfile(profile);
    }
}

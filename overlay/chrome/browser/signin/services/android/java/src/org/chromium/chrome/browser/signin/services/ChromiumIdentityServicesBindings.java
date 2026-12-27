package org.chromium.chrome.browser.signin.services;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(IdentityServicesProvider.NativeBindings.class)
public final class ChromiumIdentityServicesBindings
        implements IdentityServicesProvider.NativeBindings {
    @Override
    public IdentityServicesProvider.Natives get() {
        return IdentityServicesProviderJni.get();
    }
}

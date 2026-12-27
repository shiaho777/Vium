package org.chromium.components.security_state;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(SecurityStateModel.NativeBindings.class)
public final class ChromiumSecurityStateBindings implements SecurityStateModel.NativeBindings {
    @Override
    public SecurityStateModel.Natives get() {
        return SecurityStateModelJni.get();
    }
}

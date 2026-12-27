package org.chromium.chrome.browser.glic;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(GlicEnabling.NativeBindings.class)
public final class ChromiumGlicEnabling implements GlicEnabling.NativeBindings {
    @Override
    public GlicEnabling.Natives get() {
        return GlicEnablingJni.get();
    }
}

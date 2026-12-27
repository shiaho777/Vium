package org.chromium.chrome.browser.optimization_guide;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;

@NullMarked
@ServiceImpl(OptimizationGuideBridgeFactory.Backend.class)
public final class ChromiumOptimizationGuide implements OptimizationGuideBridgeFactory.Backend {
    @Override
    public @Nullable OptimizationGuideBridge getForProfile(Profile profile) {
        return OptimizationGuideBridgeFactoryJni.get().getForProfile(profile);
    }
}

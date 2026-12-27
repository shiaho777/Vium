package org.chromium.chrome.browser.composeplate;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ComposeplateUtils.EligibilityBackend.class)
public final class ChromiumComposeplateEligibility implements ComposeplateUtils.EligibilityBackend {
    @Override
    public ComposeplateUtils.Natives get() {
        return ComposeplateUtilsJni.get();
    }
}

package org.chromium.chrome.browser.metrics;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(UmaUtils.Sampling.class)
public final class ChromiumUmaSampling implements UmaUtils.Sampling {
    @Override
    public UmaUtils.Natives get() {
        return UmaUtilsJni.get();
    }
}

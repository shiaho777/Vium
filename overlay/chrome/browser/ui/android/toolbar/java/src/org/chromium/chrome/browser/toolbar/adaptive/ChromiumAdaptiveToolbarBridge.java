package org.chromium.chrome.browser.toolbar.adaptive;

import android.util.Pair;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;

import java.util.List;

@NullMarked
@ServiceImpl(AdaptiveToolbarBridge.NativeBindings.class)
public final class ChromiumAdaptiveToolbarBridge implements AdaptiveToolbarBridge.NativeBindings {
    @Override
    public void getRankedSessionVariantButtons(
            Profile profile,
            boolean useRawResults,
            Callback<Pair<Boolean, List<Integer>>> callback) {
        AdaptiveToolbarBridgeJni.get()
                .getRankedSessionVariantButtons(profile, useRawResults, callback);
    }
}

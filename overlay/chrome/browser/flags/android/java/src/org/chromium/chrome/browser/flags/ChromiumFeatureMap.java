package org.chromium.chrome.browser.flags;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ChromeFeatureMap.NativeBindings.class)
public final class ChromiumFeatureMap implements ChromeFeatureMap.NativeBindings {
    @Override
    public long getNativeMap() {
        return ChromeFeatureMapJni.get().getNativeMap();
    }
}

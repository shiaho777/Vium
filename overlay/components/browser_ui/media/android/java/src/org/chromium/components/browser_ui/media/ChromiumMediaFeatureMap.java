package org.chromium.components.browser_ui.media;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(MediaFeatureMap.NativeBindings.class)
public final class ChromiumMediaFeatureMap implements MediaFeatureMap.NativeBindings {
    @Override
    public long getNativeMap() {
        return MediaFeatureMapJni.get().getNativeMap();
    }
}

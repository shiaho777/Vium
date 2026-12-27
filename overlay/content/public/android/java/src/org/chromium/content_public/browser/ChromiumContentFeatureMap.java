package org.chromium.content_public.browser;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ContentFeatureMap.NativeBindings.class)
public final class ChromiumContentFeatureMap implements ContentFeatureMap.NativeBindings {
    @Override
    public long getNativeMap() {
        return ContentFeatureMapJni.get().getNativeMap();
    }
}

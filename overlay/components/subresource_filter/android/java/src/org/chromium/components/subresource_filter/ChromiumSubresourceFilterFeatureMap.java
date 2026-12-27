package org.chromium.components.subresource_filter;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(SubresourceFilterFeatureMap.NativeBindings.class)
public final class ChromiumSubresourceFilterFeatureMap implements SubresourceFilterFeatureMap.NativeBindings {
    @Override
    public long getNativeMap() {
        return SubresourceFilterFeatureMapJni.get().getNativeMap();
    }
}

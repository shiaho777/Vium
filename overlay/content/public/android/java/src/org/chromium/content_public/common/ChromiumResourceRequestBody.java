package org.chromium.content_public.common;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ResourceRequestBody.NativeBindings.class)
public final class ChromiumResourceRequestBody implements ResourceRequestBody.NativeBindings {
    @Override
    public ResourceRequestBody.Natives get() {
        return ResourceRequestBodyJni.get();
    }
}

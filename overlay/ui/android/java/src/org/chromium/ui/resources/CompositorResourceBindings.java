package org.chromium.ui.resources;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public interface CompositorResourceBindings {
    @Nullable CompositorResourceBindings INSTANCE =
            ServiceLoaderUtil.maybeCreate(CompositorResourceBindings.class);

    ResourceFactory.Natives getFactory();

    ResourceManager.Natives getManager();

    static CompositorResourceBindings require() {
        var bindings = INSTANCE;
        if (bindings == null) throw new IllegalStateException("Missing native resource bindings");
        return bindings;
    }
}

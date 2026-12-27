package org.chromium.ui.resources;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(CompositorResourceBindings.class)
public final class ChromiumCompositorResourceBindings implements CompositorResourceBindings {
    @Override
    public ResourceFactory.Natives getFactory() {
        return ResourceFactoryJni.get();
    }

    @Override
    public ResourceManager.Natives getManager() {
        return ResourceManagerJni.get();
    }
}

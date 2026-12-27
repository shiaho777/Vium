package org.chromium.chrome.browser.actor;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ActorKeyedServiceFactory.NativeBindings.class)
public final class ChromiumActorKeyedService implements ActorKeyedServiceFactory.NativeBindings {
    @Override
    public ActorKeyedServiceFactory.Natives get() {
        return ActorKeyedServiceFactoryJni.get();
    }
}

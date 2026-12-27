package org.chromium.chrome.browser.actor.ui;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ActorUiTabController.NativeBindings.class)
public final class ChromiumActorUi implements ActorUiTabController.NativeBindings {
    @Override
    public ActorUiTabController.Natives get() {
        return ActorUiTabControllerJni.get();
    }
}

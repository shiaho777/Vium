package org.chromium.components.webapps;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ChromiumInstallDialogBindings.class)
public final class ChromiumInstallDialogBindingsImpl implements ChromiumInstallDialogBindings {
    @Override
    public AddToHomescreenCoordinator.Natives coordinator() {
        return AddToHomescreenCoordinatorJni.get();
    }

    @Override
    public AddToHomescreenMediator.Natives mediator() {
        return AddToHomescreenMediatorJni.get();
    }
}

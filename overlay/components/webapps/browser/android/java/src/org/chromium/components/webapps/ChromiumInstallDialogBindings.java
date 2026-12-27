package org.chromium.components.webapps;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
interface ChromiumInstallDialogBindings {
    AddToHomescreenCoordinator.Natives coordinator();

    AddToHomescreenMediator.Natives mediator();

    static ChromiumInstallDialogBindings get() {
        var bindings = Holder.INSTANCE;
        if (bindings == null) throw new IllegalStateException("Chromium install dialog is unavailable");
        return bindings;
    }

    final class Holder {
        private static final @Nullable ChromiumInstallDialogBindings INSTANCE =
                ServiceLoaderUtil.maybeCreate(ChromiumInstallDialogBindings.class);
    }
}

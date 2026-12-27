package org.chromium.components.permissions;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public interface PermissionNativeBindings {
    @Nullable PermissionNativeBindings INSTANCE =
            ServiceLoaderUtil.maybeCreate(PermissionNativeBindings.class);

    PermissionDialogDelegate.Natives getDialogDelegate();

    PermissionUtil.Natives getPermissionUtil();

    static PermissionNativeBindings require() {
        var bindings = INSTANCE;
        if (bindings == null) {
            throw new IllegalStateException("Missing Chromium permission bindings");
        }
        return bindings;
    }
}

package org.chromium.components.permissions;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(PermissionNativeBindings.class)
public final class ChromiumPermissionNativeBindings implements PermissionNativeBindings {
    @Override
    public PermissionDialogDelegate.Natives getDialogDelegate() {
        return PermissionDialogDelegateJni.get();
    }

    @Override
    public PermissionUtil.Natives getPermissionUtil() {
        return PermissionUtilJni.get();
    }
}

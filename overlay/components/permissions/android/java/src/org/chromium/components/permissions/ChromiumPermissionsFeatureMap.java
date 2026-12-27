package org.chromium.components.permissions;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(PermissionsAndroidFeatureMap.NativeBindings.class)
public final class ChromiumPermissionsFeatureMap implements PermissionsAndroidFeatureMap.NativeBindings {
    @Override
    public long getNativeMap() {
        return PermissionsAndroidFeatureMapJni.get().getNativeMap();
    }
}

package org.chromium.chrome.browser.profiles;

import org.jni_zero.CalledByNative;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;

@NullMarked
final class NativeProfileKey extends ProfileKey {
    @CalledByNative
    NativeProfileKey(long nativeProfileKeyAndroid, long nativeSimpleFactoryKey) {
        super(
                nativeProfileKeyAndroid,
                nativeSimpleFactoryKey,
                NativeProfileKeyJni.get().isOffTheRecord(nativeProfileKeyAndroid));
    }

    @Override
    public ProfileKey getOriginalKey() {
        return NativeProfileKeyJni.get().getOriginalKey(getNativePointer());
    }

    @NativeMethods
    interface Natives {
        ProfileKey getOriginalKey(long nativeProfileKeyAndroid);

        boolean isOffTheRecord(long nativeProfileKeyAndroid);
    }
}

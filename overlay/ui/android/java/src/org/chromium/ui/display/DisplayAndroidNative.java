package org.chromium.ui.display;

import org.jni_zero.JNINamespace;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@JNINamespace("ui")
@NullMarked
final class DisplayAndroidNative {
    private DisplayAndroidNative() {}

    static boolean hasNativeScreen() {
        return true;
    }

    static Natives get() {
        return DisplayAndroidNativeJni.get();
    }

    @NativeMethods
    interface Natives {
        void updateDisplay(
                long nativeDisplayAndroidManager,
                int sdkDisplayId,
                @Nullable String label,
                int[] bounds,
                int[] workArea,
                int width,
                int height,
                float dipScale,
                float xDpi,
                float yDpi,
                int rotationDegrees,
                int bitsPerPixel,
                int bitsPerComponent,
                boolean isWideColorGamut,
                boolean isHdr,
                float hdrMaxLuminanceRatio,
                boolean isInternal);

        void removeDisplay(long nativeDisplayAndroidManager, int sdkDisplayId);

        void setPrimaryDisplayId(long nativeDisplayAndroidManager, int sdkDisplayId);

        int getDisplaySdkMatching(
                long nativeDisplayAndroidManager, int x, int y, int width, int height);
    }
}

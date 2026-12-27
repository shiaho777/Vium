package org.chromium.ui.display;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
final class DisplayAndroidNative {
    private DisplayAndroidNative() {}

    static boolean hasNativeScreen() {
        return false;
    }

    static @Nullable Natives get() {
        return null;
    }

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

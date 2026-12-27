package org.chromium.ui.base;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@JNINamespace("ui")
@NullMarked
final class WindowAndroidNative {
    private WindowAndroidNative() {}

    static boolean hasNativeWindow() {
        return true;
    }

    static Natives get() {
        return WindowAndroidNativeJni.get();
    }

    @NativeMethods
    interface Natives {
        long init(
                WindowAndroid caller,
                int displayId,
                float scrollFactor,
                boolean windowIsWideColorGamut);

        void onVisibilityChanged(long nativeWindowAndroid, boolean visible);

        void onOcclusionChanged(long nativeWindowAndroid, boolean occluded);

        void onActivityStopped(long nativeWindowAndroid);

        void onActivityStarted(long nativeWindowAndroid);

        void onUpdateRefreshRate(long nativeWindowAndroid, float refreshRate);

        void onUpdateDisplayId(long nativeWindowAndroid, int displayId);

        void destroy(long nativeWindowAndroid);

        void onSupportedRefreshRatesUpdated(
                long nativeWindowAndroid, float @Nullable [] supportedRefreshRates);

        void onAdaptiveRefreshRateInfoChanged(
                long nativeWindowAndroid,
                boolean supportsAdaptiveRefreshRate,
                float suggestedFrameRateHigh,
                @JniType("std::vector<jfloat>") float[] framePerSecondArray,
                @JniType("std::vector<jfloat>") float[] dpPerSecondArray);

        void onOverlayTransformUpdated(long nativeWindowAndroid);

        void sendUnfoldLatencyBeginTimestamp(long nativeWindowAndroid, long beginTimestampMs);

        void onWindowPointerLockRelease(long nativeWindowAndroid);

        void onWindowPositionChanged(long nativeWindowAndroid);
    }
}

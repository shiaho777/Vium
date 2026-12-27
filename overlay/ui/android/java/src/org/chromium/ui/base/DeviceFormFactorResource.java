package org.chromium.ui.base;

import android.content.Context;

import org.jni_zero.CalledByNative;

import org.chromium.base.ContextUtils;
import org.chromium.base.ResettersForTesting;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.ui.R;

@NullMarked
final class DeviceFormFactorResource {
    static final int SCREEN_BUCKET_TABLET = 2;

    private static @Nullable Boolean sIsTabletForTesting;

    private DeviceFormFactorResource() {}

    @CalledByNative
    static boolean isTablet() {
        if (sIsTabletForTesting != null) return sIsTabletForTesting;
        return getScreenWidthBucket(ContextUtils.getApplicationContext()) >= SCREEN_BUCKET_TABLET;
    }

    static int getScreenWidthBucket(Context context) {
        return context.getResources().getInteger(R.integer.min_screen_width_bucket);
    }

    static void setIsTabletForTesting(@Nullable Boolean isTablet) {
        sIsTabletForTesting = isTablet;
        ResettersForTesting.register(() -> sIsTabletForTesting = null);
    }
}

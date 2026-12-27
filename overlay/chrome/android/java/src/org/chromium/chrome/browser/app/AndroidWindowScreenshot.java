package org.chromium.chrome.browser.app;

import android.graphics.Bitmap;
import android.view.PixelCopy;
import android.view.Window;
import android.view.WindowManager.LayoutParams;

import org.chromium.base.Callback;
import org.chromium.base.ThreadUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public final class AndroidWindowScreenshot {
    private AndroidWindowScreenshot() {}

    public static boolean isSecure(Window window) {
        return (window.getAttributes().flags & LayoutParams.FLAG_SECURE) != 0;
    }

    public static boolean capture(
            Window window, int scaledDimension, Callback<@Nullable Bitmap> onComplete) {
        if (isSecure(window)) return false;
        var decor = window.peekDecorView();
        if (decor == null || !decor.isAttachedToWindow()) return false;
        int width = decor.getWidth();
        int height = decor.getHeight();
        if (width <= 0 || height <= 0) return false;
        float scale = scaledDimension > 0 ? (float) scaledDimension / Math.max(width, height) : 1;
        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(
                    Math.max(1, Math.round(width * scale)),
                    Math.max(1, Math.round(height * scale)),
                    Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError failure) {
            return false;
        }
        try {
            PixelCopy.request(
                    window,
                    bitmap,
                    result -> {
                        if (result == PixelCopy.SUCCESS && !isSecure(window)) {
                            onComplete.onResult(bitmap);
                        } else {
                            bitmap.recycle();
                            onComplete.onResult(null);
                        }
                    },
                    ThreadUtils.getUiThreadHandler());
        } catch (IllegalArgumentException failure) {
            bitmap.recycle();
            return false;
        }
        return true;
    }
}

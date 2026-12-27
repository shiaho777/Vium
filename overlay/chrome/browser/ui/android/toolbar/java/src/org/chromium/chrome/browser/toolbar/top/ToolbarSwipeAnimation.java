package org.chromium.chrome.browser.toolbar.top;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.function.Consumer;

@NullMarked
final class ToolbarSwipeAnimation {
    private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF mDestination = new RectF();
    private @Nullable Bitmap mAdjacentToolbar;
    private float mCurrentTabOffset;
    private float mAdjacentTabOffset;
    private boolean mShowAdjacentTab;

    void captureAdjacentToolbar(int width, int height, Consumer<Canvas> renderer) {
        mAdjacentToolbar = null;
        if (width <= 0 || height <= 0) return;

        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError failure) {
            return;
        }
        renderer.accept(new Canvas(bitmap));
        mAdjacentToolbar = bitmap;
    }

    void setOffsets(float currentTabOffset, float adjacentTabOffset, boolean showAdjacentTab) {
        mCurrentTabOffset = currentTabOffset;
        mAdjacentTabOffset = adjacentTabOffset;
        mShowAdjacentTab = showAdjacentTab;
    }

    float getCurrentTabOffset() {
        return mCurrentTabOffset;
    }

    void drawAdjacentToolbar(Canvas canvas, float left, float top) {
        var bitmap = mAdjacentToolbar;
        if (!mShowAdjacentTab || bitmap == null) return;

        left += mAdjacentTabOffset;
        mDestination.set(left, top, left + bitmap.getWidth(), top + bitmap.getHeight());
        canvas.drawBitmap(bitmap, null, mDestination, mPaint);
    }
}

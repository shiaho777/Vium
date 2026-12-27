package org.chromium.chrome.browser.compositor.layouts;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
final class ToolbarSwipeView extends View {
    static final class Page {
        private @Nullable Bitmap mBitmap;
    }

    private final RectF mViewport = new RectF();
    private final RectF mBitmapBounds = new RectF();
    private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private @Nullable Page mLeftPage;
    private @Nullable Page mRightPage;
    private float mLeftOffset;
    private float mRightOffset;
    private int mBackgroundColor;

    ToolbarSwipeView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void setBitmap(Page page, @Nullable Bitmap bitmap) {
        page.mBitmap = bitmap;
        invalidate();
    }

    void setFrame(
            RectF viewport,
            int backgroundColor,
            @Nullable Page leftPage,
            float leftOffset,
            @Nullable Page rightPage,
            float rightOffset) {
        mViewport.set(viewport);
        mBackgroundColor = backgroundColor;
        mLeftPage = leftPage;
        mLeftOffset = leftOffset;
        mRightPage = rightPage;
        mRightOffset = rightOffset;
        invalidate();
    }

    void clear() {
        mLeftPage = null;
        mRightPage = null;
        mViewport.setEmpty();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int restoreCount = canvas.save();
        if (canvas.clipRect(mViewport)) {
            canvas.drawColor(mBackgroundColor);
            drawPage(canvas, mLeftPage, mLeftOffset);
            drawPage(canvas, mRightPage, mRightOffset);
        }
        canvas.restoreToCount(restoreCount);
    }

    private void drawPage(Canvas canvas, @Nullable Page page, float offset) {
        Bitmap bitmap = page == null ? null : page.mBitmap;
        if (bitmap == null || bitmap.isRecycled()) return;

        float left = mViewport.left + offset;
        float width = mViewport.width();
        if (left >= mViewport.right || left + width <= mViewport.left) return;
        float height = width * bitmap.getHeight() / bitmap.getWidth();
        mBitmapBounds.set(left, mViewport.top, left + width, mViewport.top + height);
        canvas.drawBitmap(bitmap, null, mBitmapBounds, mPaint);
    }
}

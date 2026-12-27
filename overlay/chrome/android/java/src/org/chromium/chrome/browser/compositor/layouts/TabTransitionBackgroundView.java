package org.chromium.chrome.browser.compositor.layouts;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public final class TabTransitionBackgroundView extends View {
    private final LayoutRenderHost mRenderHost;
    private final RectF mViewport = new RectF();
    private final RectF mNewViewport = new RectF();
    private final RectF mBitmapBounds = new RectF();
    private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private @Nullable Bitmap mThumbnail;
    private @Nullable Integer mTabColor;
    private int mFallbackColor;

    private TabTransitionBackgroundView(
            Context context,
            LayoutRenderHost renderHost,
            @Nullable Integer tabColor,
            boolean sensitive) {
        super(context);
        mRenderHost = renderHost;
        mTabColor = tabColor;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            setContentSensitivity(CONTENT_SENSITIVITY_SENSITIVE);
        }
    }

    public static @Nullable TabTransitionBackgroundView attach(
            LayoutRenderHost renderHost, @Nullable Integer tabColor, boolean sensitive) {
        ViewGroup container = renderHost.getAndroidViewCompositorContainer();
        if (container == null) return null;

        var background =
                new TabTransitionBackgroundView(
                        container.getContext(), renderHost, tabColor, sensitive);
        background.updateViewport();
        container.addView(
                background,
                new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return background;
    }

    public void updateViewport() {
        mRenderHost.getAndroidViewCompositorViewport(mNewViewport);
        if (mViewport.equals(mNewViewport)) return;
        mViewport.set(mNewViewport);
        invalidate();
    }

    public void setFallbackColor(int color) {
        mFallbackColor = color;
        invalidate();
    }

    public void setThumbnail(@Nullable Bitmap thumbnail) {
        mThumbnail = thumbnail;
        invalidate();
    }

    public void clearPage() {
        mTabColor = null;
        setThumbnail(null);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            setContentSensitivity(CONTENT_SENSITIVITY_AUTO);
        }
    }

    public void detach() {
        if (getParent() instanceof ViewGroup container) container.removeView(this);
        mThumbnail = null;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(mTabColor == null ? mFallbackColor : mTabColor);
        var thumbnail = mThumbnail;
        if (thumbnail == null || thumbnail.isRecycled() || mViewport.isEmpty()) return;

        int restoreCount = canvas.save();
        if (canvas.clipRect(mViewport)) {
            float height = mViewport.width() * thumbnail.getHeight() / thumbnail.getWidth();
            mBitmapBounds.set(
                    mViewport.left, mViewport.top, mViewport.right, mViewport.top + height);
            canvas.drawBitmap(thumbnail, null, mBitmapBounds, mPaint);
        }
        canvas.restoreToCount(restoreCount);
    }
}

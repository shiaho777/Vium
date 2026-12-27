package org.chromium.chrome.browser.share.long_screenshots;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.webkit.WebView;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.app.AndroidWindowScreenshot;
import org.chromium.chrome.browser.share.long_screenshots.LongScreenshotsUtils.BitmapGeneratorStatus;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabObserver;
import org.chromium.url.GURL;

@NullMarked
public final class WebViewLongScreenshotCapture implements LongScreenshotCapture {
    private static final int VIEWPORTS_ABOVE = 2;
    private static final int CAPTURE_VIEWPORTS = 7;
    private static final int MAX_PIXELS = 12_000_000;
    private static final long CAPTURE_TIMEOUT_MS = 12_000;

    @ServiceImpl(LongScreenshotCapture.Factory.class)
    public static final class FactoryImpl implements LongScreenshotCapture.Factory {
        @Override
        public LongScreenshotCapture create(Activity activity, Tab tab) {
            return new WebViewLongScreenshotCapture(activity, tab);
        }
    }

    private final Activity mActivity;
    private final Tab mTab;
    private @Nullable Capture mActive;

    WebViewLongScreenshotCapture(Activity activity, Tab tab) {
        mActivity = activity;
        mTab = tab;
    }

    @Override
    public void capture(Completion completion) {
        if (mActive != null || !(mTab.getView() instanceof WebView view)) {
            completion.onCapture(null, BitmapGeneratorStatus.GENERATION_ERROR);
            return;
        }
        var capture = new Capture(view, completion);
        mActive = capture;
        capture.start();
    }

    private final class Capture implements TabObserver {
        private final WebView mView;
        private final Completion mCompletion;
        private final GURL mUrl;
        private final int mInitialX;
        private final int mInitialY;
        private final Rect mViewport = new Rect();
        private final Handler mHandler = new Handler(Looper.getMainLooper());
        private final Runnable mTimeout = () -> fail(BitmapGeneratorStatus.GENERATION_ERROR);

        private @Nullable Bitmap mOutput;
        private int mContentHeight;
        private int mStartY;
        private int mNextY;
        private int mEndY;
        private int mLastScroll;
        private int mViewportWidth;
        private int mViewportHeight;
        private double mScale;
        private boolean mObserved;
        private boolean mCanRestore = true;

        Capture(WebView view, Completion completion) {
            mView = view;
            mCompletion = completion;
            mUrl = mTab.getUrl();
            mInitialX = view.getScrollX();
            mInitialY = view.getScrollY();
            mLastScroll = mInitialY;
        }

        @SuppressWarnings("deprecation")
        void start() {
            if (!isCurrent() || !getViewport(mViewport) || mViewport.isEmpty()) {
                fail(BitmapGeneratorStatus.GENERATION_ERROR);
                return;
            }
            mViewportWidth = mView.getWidth();
            mViewportHeight = mView.getHeight();
            mContentHeight = Math.max(
                    mViewportHeight, Math.round(mView.getContentHeight() * mView.getScale()));
            int available = mContentHeight - mViewportHeight + mViewport.height();
            int height = (int) Math.min(available, (long) mViewport.height() * CAPTURE_VIEWPORTS);
            int offset = Math.max(0, mInitialY - mViewport.height() * VIEWPORTS_ABOVE);
            mStartY = mViewport.top + Math.min(available - height, offset);
            mNextY = mStartY;
            mEndY = mStartY + height;
            mScale = Math.min(1, Math.sqrt((double) MAX_PIXELS / ((long) mViewport.width() * height)));
            try {
                mOutput = Bitmap.createBitmap(
                        Math.max(1, (int) Math.round(mViewport.width() * mScale)),
                        Math.max(1, scaledY(mEndY)),
                        Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError failure) {
                fail(BitmapGeneratorStatus.INSUFFICIENT_MEMORY);
                return;
            }

            mTab.addObserver(this);
            mObserved = true;
            mHandler.postDelayed(mTimeout, CAPTURE_TIMEOUT_MS);
            requestTile();
        }

        private void requestTile() {
            if (!isCurrent()) {
                fail(BitmapGeneratorStatus.GENERATION_ERROR);
                return;
            }
            int scrollY = Math.min(mContentHeight - mViewportHeight, mNextY - mViewport.top);
            if (scrollY == mLastScroll) {
                copyTile();
                return;
            }
            mView.scrollTo(mInitialX, scrollY);
            mLastScroll = mView.getScrollY();
            mView.postVisualStateCallback(
                    mNextY,
                    new WebView.VisualStateCallback() {
                        @Override
                        public void onComplete(long requestId) {
                            mView.postOnAnimationDelayed(Capture.this::copyTile, 32);
                        }
                    });
            mView.invalidate();
        }

        private void copyTile() {
            if (!isCurrent()) {
                fail(BitmapGeneratorStatus.GENERATION_ERROR);
                return;
            }
            int localTop = mNextY - mLastScroll;
            int localBottom = Math.min(mViewport.bottom, mEndY - mLastScroll);
            if (localTop < mViewport.top || localTop >= localBottom) {
                fail(BitmapGeneratorStatus.GENERATION_ERROR);
                return;
            }
            int next = localBottom + mLastScroll;
            var output = mOutput;
            if (output == null) return;
            int height = scaledY(next) - scaledY(mNextY);
            if (height == 0) {
                finish(BitmapGeneratorStatus.CAPTURE_COMPLETE, output);
                return;
            }
            Bitmap tile;
            try {
                tile = Bitmap.createBitmap(output.getWidth(), height, Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError failure) {
                fail(BitmapGeneratorStatus.INSUFFICIENT_MEMORY);
                return;
            }
            var origin = new int[2];
            mView.getLocationInWindow(origin);
            var source = new Rect(mViewport.left, localTop, mViewport.right, localBottom);
            source.offset(origin[0], origin[1]);
            try {
                PixelCopy.request(
                        mActivity.getWindow(),
                        source,
                        tile,
                        result -> onTileCopied(result, tile, next),
                        mHandler);
            } catch (IllegalArgumentException failure) {
                tile.recycle();
                fail(BitmapGeneratorStatus.GENERATION_ERROR);
            }
        }

        private void onTileCopied(int result, Bitmap tile, int next) {
            var output = mOutput;
            if (result != PixelCopy.SUCCESS || !isCurrent() || output == null) {
                tile.recycle();
                fail(BitmapGeneratorStatus.GENERATION_ERROR);
                return;
            }
            new Canvas(output).drawBitmap(tile, 0, scaledY(mNextY), null);
            tile.recycle();
            mNextY = next;
            if (mNextY == mEndY) finish(BitmapGeneratorStatus.CAPTURE_COMPLETE, output);
            else requestTile();
        }

        private int scaledY(int y) {
            return (int) Math.round((y - mStartY) * mScale);
        }

        private boolean getViewport(Rect viewport) {
            if (!mView.getLocalVisibleRect(viewport)) return false;
            viewport.offset(-mView.getScrollX(), -mView.getScrollY());
            return true;
        }

        private boolean isCurrent() {
            if (mActive != this || mActivity.isFinishing() || mActivity.isDestroyed()
                    || AndroidWindowScreenshot.isSecure(mActivity.getWindow()) || !mView.isShown()
                    || !isSamePage() || mView.getScrollY() != mLastScroll
                    || mView.getScrollX() != mInitialX) {
                return false;
            }
            if (mViewportWidth == 0) return true;
            var visible = new Rect();
            return mView.getWidth() == mViewportWidth && mView.getHeight() == mViewportHeight
                    && getViewport(visible) && visible.equals(mViewport);
        }

        private boolean isSamePage() {
            return mView.isAttachedToWindow() && mView == mTab.getView() && mUrl.equals(mTab.getUrl());
        }

        @Override
        public void onPageLoadStarted(Tab tab, GURL url) {
            mCanRestore = false;
            fail(BitmapGeneratorStatus.GENERATION_ERROR);
        }

        @Override
        public void onHidden(Tab tab, int type) {
            fail(BitmapGeneratorStatus.GENERATION_ERROR);
        }

        @Override
        public void onContentChanged(Tab tab) {
            if (!isSamePage()) fail(BitmapGeneratorStatus.GENERATION_ERROR);
        }

        @Override
        public void onDestroyed(Tab tab) {
            mCanRestore = false;
            fail(BitmapGeneratorStatus.GENERATION_ERROR);
        }

        private void fail(@BitmapGeneratorStatus int status) {
            finish(status, null);
        }

        private void finish(@BitmapGeneratorStatus int status, @Nullable Bitmap result) {
            if (mActive != this) return;
            mActive = null;
            mHandler.removeCallbacks(mTimeout);
            if (mObserved) mTab.removeObserver(this);
            if (mCanRestore && isSamePage() && mView.getScrollY() == mLastScroll
                    && mView.getScrollX() == mInitialX) {
                mView.scrollTo(mInitialX, mInitialY);
            }
            if (mOutput != null && result == null) mOutput.recycle();
            mOutput = null;
            mCompletion.onCapture(result, status);
        }
    }
}

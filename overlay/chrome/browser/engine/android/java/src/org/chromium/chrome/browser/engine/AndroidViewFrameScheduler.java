package org.chromium.chrome.browser.engine;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewTreeObserver;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public final class AndroidViewFrameScheduler implements View.OnAttachStateChangeListener {
    private final View mView;
    private final Runnable mOnLayout;
    private final Runnable mOnFrameSubmitted;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final ViewTreeObserver.OnPreDrawListener mPreDrawListener = this::onPreDraw;
    private @Nullable ViewTreeObserver mObserver;
    private @Nullable Frame mFrame;
    private boolean mRequested;
    private boolean mDestroyed;

    public AndroidViewFrameScheduler(View view, Runnable onLayout, Runnable onFrameSubmitted) {
        mView = view;
        mOnLayout = onLayout;
        mOnFrameSubmitted = onFrameSubmitted;
        view.addOnAttachStateChangeListener(this);
        if (view.isAttachedToWindow()) onViewAttachedToWindow(view);
    }

    public boolean canDraw() {
        return !mDestroyed
                && mView.isAttachedToWindow()
                && mView.isShown()
                && mView.getWindowVisibility() == View.VISIBLE;
    }

    public void requestFrame() {
        if (mDestroyed) return;
        mRequested = true;
        scheduleIfNeeded();
    }

    public void onVisibilityChanged() {
        if (!canDraw()) cancelFrame();
        scheduleIfNeeded();
    }

    @Override
    public void onViewAttachedToWindow(View view) {
        ViewTreeObserver observer = view.getViewTreeObserver();
        mObserver = observer;
        observer.addOnPreDrawListener(mPreDrawListener);
        scheduleIfNeeded();
    }

    @Override
    public void onViewDetachedFromWindow(View view) {
        unregisterObserver();
    }

    public void destroy() {
        mDestroyed = true;
        unregisterObserver();
        mView.removeOnAttachStateChangeListener(this);
    }

    private void unregisterObserver() {
        cancelFrame();
        var observer = mObserver;
        mObserver = null;
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(mPreDrawListener);
    }

    private void cancelFrame() {
        var frame = mFrame;
        if (frame == null) return;
        mFrame = null;
        mRequested = true;
        frame.unregister();
    }

    private void scheduleIfNeeded() {
        if (mRequested && mFrame == null && canDraw()) mView.postInvalidateOnAnimation();
    }

    private boolean onPreDraw() {
        var observer = mObserver;
        if (!mRequested || mFrame != null || !canDraw() || observer == null || !observer.isAlive()) {
            return true;
        }
        mRequested = false;
        var frame = new Frame(observer, mView.isHardwareAccelerated());
        mFrame = frame;
        mOnLayout.run();
        if (mFrame == frame) frame.register();
        return true;
    }

    private final class Frame implements ViewTreeObserver.OnDrawListener, Runnable {
        private final ViewTreeObserver mFrameObserver;
        private final boolean mHardware;
        private boolean mRegistered;
        private boolean mDrawPosted;

        Frame(ViewTreeObserver observer, boolean hardware) {
            mFrameObserver = observer;
            mHardware = hardware;
        }

        void register() {
            mRegistered = true;
            if (mHardware) {
                mFrameObserver.registerFrameCommitCallback(this);
            } else {
                mFrameObserver.addOnDrawListener(this);
            }
        }

        void unregister() {
            if (!mRegistered || !mFrameObserver.isAlive()) return;
            if (mHardware) {
                mFrameObserver.unregisterFrameCommitCallback(this);
            } else {
                mFrameObserver.removeOnDrawListener(this);
            }
            mRegistered = false;
        }

        @Override
        public void onDraw() {
            if (mDrawPosted) return;
            mDrawPosted = true;
            mHandler.post(this);
        }

        @Override
        public void run() {
            if (Looper.myLooper() != mHandler.getLooper()) {
                mHandler.post(this);
                return;
            }
            if (mFrame != this) return;
            mFrame = null;
            unregister();
            mOnFrameSubmitted.run();
            scheduleIfNeeded();
        }
    }
}

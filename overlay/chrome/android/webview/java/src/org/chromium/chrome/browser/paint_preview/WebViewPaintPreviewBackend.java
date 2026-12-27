package org.chromium.chrome.browser.paint_preview;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;

import org.chromium.base.lifetime.Destroyable;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.app.AndroidWindowScreenshot;
import org.chromium.chrome.browser.metrics.UmaUtils;
import org.chromium.chrome.browser.paint_preview.StartupPaintPreviewMetrics.ExitCause;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabObserver;
import org.chromium.chrome.browser.tab.TabViewProvider;
import org.chromium.chrome.browser.tabmodel.TabModelSelector;
import org.chromium.components.browser_ui.styles.ChromeColors;
import org.chromium.ui.widget.Toast;
import org.chromium.url.GURL;

import java.util.IdentityHashMap;

@NullMarked
@ServiceImpl(PaintPreviewBackend.class)
public final class WebViewPaintPreviewBackend implements PaintPreviewBackend {
    private static final long STARTUP_PREVIEW_TIMEOUT_MS = 8000;
    private final IdentityHashMap<Tab, Preview> mPreviews = new IdentityHashMap<>();

    @Override
    public @Nullable Destroyable onRestoreCompleted(
            Profile profile, TabModelSelector selector, boolean audit) {
        return null;
    }

    @Override
    public void showOnRestore(StartupRequest request) {
        Tab tab = request.tab();
        var thumbnails = request.thumbnails().get();
        if (thumbnails == null || !isEligible(tab) || mPreviews.containsKey(tab)) return;

        var preview = new Preview(tab, request);
        preview.observe();
        thumbnails.getLocalThumbnailForStartup(tab, preview::show);
    }

    @Override
    public void showDemo(@Nullable Tab tab) {
        if (tab == null || mPreviews.containsKey(tab)) return;
        Bitmap snapshot = isEligible(tab) ? tab.getPageSession().captureThumbnail(1f) : null;
        if (snapshot != null) {
            var preview = new Preview(tab, null);
            preview.observe();
            preview.show(snapshot);
        }
        Toast.makeText(
                        tab.getContext(),
                        isShowing(tab) ? R.string.paint_preview_demo_capture_success
                                : R.string.paint_preview_demo_capture_failure,
                        Toast.LENGTH_LONG)
                .show();
    }

    public boolean isShowing(Tab tab) {
        var preview = mPreviews.get(tab);
        return preview != null && tab.getTabViewManager().isShowing(preview);
    }

    private static boolean isEligible(Tab tab) {
        var window = tab.getWindowAndroid();
        var activity = window == null ? null : window.getActivity().get();
        var scheme = tab.getUrl().getScheme();
        return !tab.isOffTheRecord() && !tab.isNativePage() && !tab.isShowingErrorPage()
                && (activity == null || !AndroidWindowScreenshot.isSecure(activity.getWindow()))
                && ("http".equals(scheme) || "https".equals(scheme));
    }

    private final class Preview implements TabObserver, TabViewProvider {
        private final Tab mTab;
        private final GURL mUrl;
        private final @Nullable StartupRequest mRequest;
        private final StartupPaintPreviewMetrics mMetrics = new StartupPaintPreviewMetrics();
        private final Handler mHandler = new Handler(Looper.getMainLooper());
        private final Runnable mTimeout = () -> dismiss(null);

        private @Nullable ImageView mImage;
        private boolean mPrepared;
        private boolean mDisplayed;

        Preview(Tab tab, @Nullable StartupRequest request) {
            mTab = tab;
            mUrl = tab.getUrl();
            mRequest = request;
            if (request != null) {
                for (var observer : request.metricsObservers()) mMetrics.addMetricsObserver(observer);
            }
        }

        void observe() {
            mPreviews.put(mTab, this);
            mTab.addObserver(this);
            if (mRequest != null) mHandler.postDelayed(mTimeout, STARTUP_PREVIEW_TIMEOUT_MS);
        }

        void show(@Nullable Bitmap bitmap) {
            if (mPreviews.get(mTab) != this) {
                if (bitmap != null) bitmap.recycle();
                return;
            }
            if (mRequest != null) mMetrics.recordHadCapture(bitmap != null);
            if (bitmap == null || !mUrl.equals(mTab.getUrl()) || mTab.isHidden() || !isEligible(mTab)) {
                if (bitmap != null) bitmap.recycle();
                dismiss(ExitCause.TAB_HIDDEN);
                return;
            }
            var image = new ImageView(mTab.getContext());
            image.setScaleType(ImageView.ScaleType.FIT_START);
            image.setImageBitmap(bitmap);
            image.setContentDescription(mTab.getTitle());
            image.setOnClickListener(unused -> dismiss(null));
            mImage = image;
            mPrepared = true;
            mTab.getTabViewManager().addTabViewProvider(this);
        }

        @Override
        public void onShown() {
            if (mRequest == null) return;
            mRequest.preventProgress().onResult(true);
            if (mDisplayed) return;
            mDisplayed = true;
            mRequest.simulateProgressCompletion().run();
            mMetrics.onShown();
            mMetrics.onFirstPaint(mRequest.activityCreationTime(),
                    () -> UmaUtils.hasComeToForegroundWithNative()
                            && !UmaUtils.hasComeToBackgroundWithNative());
        }

        @Override
        public void onHidden() {
            if (mDisplayed && mRequest != null) mRequest.preventProgress().onResult(false);
        }

        @Override
        public void onPageLoadFinished(Tab tab, GURL url) {
            if (mRequest != null) {
                mMetrics.onTabLoadFinished();
                dismiss(ExitCause.TAB_FINISHED_LOADING);
            }
        }

        @Override
        public void onPageLoadFailed(Tab tab, int errorCode) {
            dismiss(null);
        }

        @Override
        public void onUrlUpdated(Tab tab) {
            if (!mUrl.equals(tab.getUrl())) dismiss(ExitCause.NAVIGATION_STARTED);
        }

        @Override
        public void onHidden(Tab tab, int type) {
            dismiss(ExitCause.TAB_HIDDEN);
        }

        @Override
        public void onDestroyed(Tab tab) {
            dismiss(ExitCause.TAB_DESTROYED);
        }

        private void dismiss(@Nullable @ExitCause Integer cause) {
            if (mPreviews.get(mTab) != this) return;
            mPreviews.remove(mTab);
            mHandler.removeCallbacks(mTimeout);
            mTab.removeObserver(this);
            if (mPrepared) mTab.getTabViewManager().removeTabViewProvider(this);
            if (mImage != null) mImage.setImageDrawable(null);
            mImage = null;
            if (mDisplayed && mRequest != null) {
                mRequest.preventProgress().onResult(false);
                if (cause != null) mMetrics.recordExitMetrics(cause, 0);
            }
        }

        @Override
        public @Type int getTabViewProviderType() {
            return Type.PAINT_PREVIEW;
        }

        @Override
        public @Nullable View getView() {
            return mImage;
        }

        @Override
        public int getBackgroundColor(Context context) {
            return ChromeColors.getPrimaryBackgroundColor(context, false);
        }
    }
}

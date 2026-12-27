package org.chromium.chrome.browser.share.long_screenshots;

import android.app.Activity;
import android.graphics.Bitmap;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.share.long_screenshots.LongScreenshotsUtils.BitmapGeneratorStatus;
import org.chromium.chrome.browser.tab.Tab;

@NullMarked
public interface LongScreenshotCapture {
    interface Factory {
        LongScreenshotCapture create(Activity activity, Tab tab);
    }

    interface Completion {
        void onCapture(@Nullable Bitmap bitmap, @BitmapGeneratorStatus int status);
    }

    void capture(Completion completion);
}

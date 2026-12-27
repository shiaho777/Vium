package org.chromium.chrome.browser.feedback;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.ui.base.WindowAndroid;

@NullMarked
@ServiceImpl(ScreenshotTask.CompositorCapture.class)
public final class ChromiumFeedbackScreenshotCapture implements ScreenshotTask.CompositorCapture {
    @Override
    public void capture(ScreenshotTask task, WindowAndroid window, int width, int height) {
        ScreenshotTaskJni.get().grabWindowSnapshotAsync(task, window, width, height);
    }
}

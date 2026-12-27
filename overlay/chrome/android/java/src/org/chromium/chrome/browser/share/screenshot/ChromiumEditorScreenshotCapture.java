package org.chromium.chrome.browser.share.screenshot;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.ui.base.WindowAndroid;

@NullMarked
@ServiceImpl(EditorScreenshotTask.CompositorCapture.class)
public final class ChromiumEditorScreenshotCapture
        implements EditorScreenshotTask.CompositorCapture {
    @Override
    public void capture(EditorScreenshotTask task, WindowAndroid window, int width, int height) {
        EditorScreenshotTaskJni.get().grabWindowSnapshotAsync(task, window, width, height);
    }
}

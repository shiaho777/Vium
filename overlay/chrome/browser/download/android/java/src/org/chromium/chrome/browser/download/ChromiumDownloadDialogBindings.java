package org.chromium.chrome.browser.download;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(DownloadDialogBridge.NativeBindings.class)
public final class ChromiumDownloadDialogBindings implements DownloadDialogBridge.NativeBindings {
    @Override
    public DownloadDialogBridge.Natives get() {
        return DownloadDialogBridgeJni.get();
    }
}

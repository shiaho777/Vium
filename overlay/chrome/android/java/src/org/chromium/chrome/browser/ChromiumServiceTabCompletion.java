package org.chromium.chrome.browser;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.content_public.browser.WebContents;

@NullMarked
@ServiceImpl(ServiceTabLauncher.Completion.class)
public final class ChromiumServiceTabCompletion implements ServiceTabLauncher.Completion {
    @Override
    public void complete(int requestId, @Nullable WebContents webContents) {
        ServiceTabLauncherJni.get().onWebContentsForRequestAvailable(requestId, webContents);
    }
}

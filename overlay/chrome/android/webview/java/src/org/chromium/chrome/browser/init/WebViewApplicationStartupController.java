package org.chromium.chrome.browser.init;

import org.chromium.base.library_loader.LibraryProcessType;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.content.browser.ServicificationStartupUma;
import org.chromium.content_public.browser.BrowserStartupController;

@NullMarked
@ServiceImpl(BrowserStartupController.class)
public final class WebViewApplicationStartupController implements BrowserStartupController {
    @Override
    public void startBrowserProcessesAsync(
            @LibraryProcessType int libraryProcessType,
            boolean startGpuProcess,
            boolean startMinimalBrowser,
            boolean singleProcess,
            StartupCallback callback) {
        ChromeBrowserInitializer.getInstance().startLocalBrowserProcessesAsync(callback);
    }

    @Override
    public void startBrowserProcessesSync(
            @LibraryProcessType int libraryProcessType,
            boolean singleProcess,
            boolean startGpuProcess) {
        if (isFullBrowserStarted()) return;
        ChromeBrowserInitializer.getInstance().handleSynchronousStartup();
    }

    @Override
    public boolean isFullBrowserStarted() {
        return ChromeBrowserInitializer.getInstance().isFullBrowserStarted();
    }

    @Override
    public boolean isRunningInMinimalBrowserMode() {
        return false;
    }

    @Override
    public boolean isNativeStarted() {
        return isFullBrowserStarted();
    }

    @Override
    public void addStartupCompletedObserver(StartupCallback callback) {
        ChromeBrowserInitializer.getInstance().addLocalProcessStartupObserver(callback);
    }

    @Override
    public void setContentMainCallbackForTests(Runnable callback) {
        throw new UnsupportedOperationException("ContentMain belongs to the WebView provider");
    }

    @Override
    public int getStartupMode(boolean startMinimalBrowser) {
        return ServicificationStartupUma.getStartupMode(isFullBrowserStarted(), false, false);
    }
}

package org.chromium.chrome.browser.tab;

import org.chromium.base.ResettersForTesting;
import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.components.find_in_page.FindSession;
import org.chromium.content_public.browser.WebContents;

@NullMarked
public final class TabNativeBridge {
    public interface Backend {
        TabImpl.Natives tab();

        TabBrowserControlsConstraintsHelper.Natives browserControls();

        TabWebContentsDelegateAndroidImpl.Natives webContentsDelegate();

        void finishReparenting(WebContents contents);

        FindSession openFindSession(WebContents contents);
    }

    private static class Holder {
        static final @Nullable Backend INSTANCE = ServiceLoaderUtil.maybeCreate(Backend.class);
    }

    private static TabImpl.@Nullable Natives sTabForTesting;
    private static TabBrowserControlsConstraintsHelper.@Nullable Natives sBrowserControlsForTesting;

    private TabNativeBridge() {}

    static TabImpl.Natives tab() {
        var testBridge = sTabForTesting;
        return testBridge != null ? testBridge : requireBackend().tab();
    }

    static @Nullable TabImpl fromWebContents(@Nullable WebContents contents) {
        var testBridge = sTabForTesting;
        if (testBridge != null) return testBridge.fromWebContents(contents);
        var backend = Holder.INSTANCE;
        return backend == null ? null : backend.tab().fromWebContents(contents);
    }

    static TabBrowserControlsConstraintsHelper.Natives browserControls() {
        var testBridge = sBrowserControlsForTesting;
        return testBridge != null ? testBridge : requireBackend().browserControls();
    }

    static TabWebContentsDelegateAndroidImpl.Natives webContentsDelegate() {
        return requireBackend().webContentsDelegate();
    }

    static void finishReparenting(WebContents contents) {
        requireBackend().finishReparenting(contents);
    }

    static FindSession openFindSession(WebContents contents) {
        return requireBackend().openFindSession(contents);
    }

    private static Backend requireBackend() {
        var backend = Holder.INSTANCE;
        if (backend == null) {
            throw new IllegalStateException("Chromium tab backend is unavailable");
        }
        return backend;
    }

    static void setTabForTesting(TabImpl.Natives bridge) {
        var previous = sTabForTesting;
        sTabForTesting = bridge;
        ResettersForTesting.register(() -> sTabForTesting = previous);
    }

    static void setBrowserControlsForTesting(TabBrowserControlsConstraintsHelper.Natives bridge) {
        var previous = sBrowserControlsForTesting;
        sBrowserControlsForTesting = bridge;
        ResettersForTesting.register(() -> sBrowserControlsForTesting = previous);
    }
}

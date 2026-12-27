package org.chromium.content_public.browser;

import org.chromium.base.Callback;
import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.ui.base.BackGestureEventSwipeEdge;
import org.chromium.ui.base.WindowAndroid;

@NullMarked
public interface WebContentsServices {
    @Nullable WebContentsServices INSTANCE =
            ServiceLoaderUtil.maybeCreate(WebContentsServices.class);

    static WebContentsServices requireInstance() {
        WebContentsServices services = INSTANCE;
        if (services == null) {
            throw new IllegalStateException("Chromium WebContents services are unavailable");
        }
        return services;
    }

    static boolean isGamepadAPIActive() {
        return INSTANCE != null && INSTANCE.hasActiveGamepadAPI();
    }

    @Nullable GestureListenerManager getGestureListenerManager(WebContents webContents);

    boolean hasActiveGamepadAPI();

    @Nullable ImeAdapter getImeAdapter(WebContents webContents);

    @Nullable WebContentsAccessibility getAccessibility(WebContents webContents);

    ViewEventSink getViewEventSink(WebContents webContents);

    RenderCoordinates getRenderCoordinates(WebContents webContents);

    @Nullable WebContents getWebContents(RenderFrameHost frameHost);

    MessagePort[] createMessagePortPair();

    SelectionPopupController getSelectionPopupController(WebContents webContents);

    @Nullable SelectionPopupController getSelectionPopupControllerNoCreate(WebContents webContents);

    @Nullable SelectionClient createSmartSelectionClient(WebContents webContents);

    void setShouldGetReadbackViewFromWindowAndroid();

    void setAllowSurfaceControlMagnifier();

    boolean needsSurfaceViewDuringSelection();

    Runnable addTopLevelWindowObserver(WebContents webContents, Callback<WindowAndroid> observer);

    @Nullable JavascriptInjector getJavascriptInjector(WebContents webContents);

    MediaSession getMediaSession(WebContents webContents);

    boolean shouldAnimateNavigationTransition(boolean forward, @BackGestureEventSwipeEdge int edge);

    boolean shouldAnimateBackForwardTransitions();
}

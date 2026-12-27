package org.chromium.content.browser;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.content.browser.accessibility.WebContentsAccessibilityImpl;
import org.chromium.content.browser.framehost.RenderFrameHostImpl;
import org.chromium.content.browser.input.ImeAdapterImpl;
import org.chromium.content.browser.navigation_transitions.BackForwardTransitionAnimationManagerImpl;
import org.chromium.content.browser.selection.SelectionPopupControllerImpl;
import org.chromium.content.browser.selection.SmartSelectionClient;
import org.chromium.content_public.browser.GestureListenerManager;
import org.chromium.content_public.browser.ImeAdapter;
import org.chromium.content_public.browser.JavascriptInjector;
import org.chromium.content_public.browser.MediaSession;
import org.chromium.content_public.browser.MessagePort;
import org.chromium.content_public.browser.RenderCoordinates;
import org.chromium.content_public.browser.RenderFrameHost;
import org.chromium.content_public.browser.SelectionClient;
import org.chromium.content_public.browser.SelectionPopupController;
import org.chromium.content_public.browser.ViewEventSink;
import org.chromium.content_public.browser.WebContents;
import org.chromium.content_public.browser.WebContentsAccessibility;
import org.chromium.content_public.browser.WebContentsServices;
import org.chromium.device.gamepad.GamepadList;
import org.chromium.ui.base.BackGestureEventSwipeEdge;
import org.chromium.ui.base.WindowAndroid;

@NullMarked
@ServiceImpl(WebContentsServices.class)
public final class ChromiumWebContentsServices implements WebContentsServices {
    @Override
    public boolean hasActiveGamepadAPI() {
        return GamepadList.isGamepadAPIActive();
    }

    @Override
    public @Nullable GestureListenerManager getGestureListenerManager(WebContents webContents) {
        return GestureListenerManagerImpl.fromWebContents(webContents);
    }

    @Override
    public @Nullable ImeAdapter getImeAdapter(WebContents webContents) {
        return ImeAdapterImpl.fromWebContents(webContents);
    }

    @Override
    public @Nullable WebContentsAccessibility getAccessibility(WebContents webContents) {
        return WebContentsAccessibilityImpl.fromWebContents(webContents);
    }

    @Override
    public ViewEventSink getViewEventSink(WebContents webContents) {
        return ViewEventSinkImpl.from(webContents);
    }

    @Override
    public RenderCoordinates getRenderCoordinates(WebContents webContents) {
        return RenderCoordinatesImpl.fromWebContents(webContents);
    }

    @Override
    public @Nullable WebContents getWebContents(RenderFrameHost frameHost) {
        var delegate = ((RenderFrameHostImpl) frameHost).getRenderFrameHostDelegate();
        return delegate instanceof WebContents webContents ? webContents : null;
    }

    @Override
    public MessagePort[] createMessagePortPair() {
        return AppWebMessagePort.createPair();
    }

    @Override
    public SelectionPopupController getSelectionPopupController(WebContents webContents) {
        var controller = SelectionPopupControllerImpl.fromWebContents(webContents);
        assert controller != null;
        return controller;
    }

    @Override
    public @Nullable SelectionPopupController getSelectionPopupControllerNoCreate(
            WebContents webContents) {
        return SelectionPopupControllerImpl.fromWebContentsNoCreate(webContents);
    }

    @Override
    public @Nullable SelectionClient createSmartSelectionClient(WebContents webContents) {
        SelectionPopupController controller = getSelectionPopupController(webContents);
        return SmartSelectionClient.fromWebContents(controller.getResultCallback(), webContents);
    }

    @Override
    public void setShouldGetReadbackViewFromWindowAndroid() {
        SelectionPopupControllerImpl.setShouldGetReadbackViewFromWindowAndroid();
    }

    @Override
    public void setAllowSurfaceControlMagnifier() {
        SelectionPopupControllerImpl.setAllowSurfaceControlMagnifier();
    }

    @Override
    public boolean needsSurfaceViewDuringSelection() {
        return !SelectionPopupControllerImpl.isMagnifierWithSurfaceControlSupported();
    }

    @Override
    public Runnable addTopLevelWindowObserver(
            WebContents webContents, Callback<WindowAndroid> observer) {
        WindowEventObserverManager manager = WindowEventObserverManager.from(webContents);
        WindowEventObserver adapter =
                new WindowEventObserver() {
                    @Override
                    public void onWindowAndroidChanged(@Nullable WindowAndroid window) {
                        if (window != null) observer.onResult(window);
                    }
                };
        manager.addObserver(adapter);
        return () -> manager.removeObserver(adapter);
    }

    @Override
    public @Nullable JavascriptInjector getJavascriptInjector(WebContents webContents) {
        return JavascriptInjectorImpl.fromWebContents(webContents);
    }

    @Override
    public MediaSession getMediaSession(WebContents webContents) {
        return MediaSessionImpl.fromWebContents(webContents);
    }

    @Override
    public boolean shouldAnimateNavigationTransition(
            boolean forward, @BackGestureEventSwipeEdge int edge) {
        return BackForwardTransitionAnimationManagerImpl.shouldAnimateNavigationTransition(
                forward, edge);
    }

    @Override
    public boolean shouldAnimateBackForwardTransitions() {
        return BackForwardTransitionAnimationManagerImpl.shouldAnimateBackForwardTransitions();
    }
}

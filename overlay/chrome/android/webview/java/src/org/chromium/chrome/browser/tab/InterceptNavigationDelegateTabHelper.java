package org.chromium.chrome.browser.tab;

import android.content.Intent;

import org.chromium.base.ContextUtils;
import org.chromium.base.DeviceInfo;
import org.chromium.base.ThreadUtils;
import org.chromium.base.UserData;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.app.tab_activity_glue.ReparentingTask;
import org.chromium.chrome.browser.engine.PageExternalNavigation;
import org.chromium.chrome.browser.multiwindow.MultiInstanceManager.NewWindowAppSource;
import org.chromium.chrome.browser.multiwindow.MultiInstanceOrchestratorFactory;
import org.chromium.components.embedder_support.util.UrlUtilities;
import org.chromium.components.external_intents.ExternalNavigationHandler;
import org.chromium.components.external_intents.ExternalNavigationHandler.OverrideUrlLoadingResultType;
import org.chromium.components.external_intents.ExternalNavigationHelper;
import org.chromium.components.external_intents.ExternalNavigationParams;
import org.chromium.components.external_intents.ExternalNavigationParams.AsyncActionTakenParams;
import org.chromium.content_public.browser.LoadUrlParams;
import org.chromium.ui.base.PageTransition;
import org.chromium.ui.base.WindowAndroid;
import org.chromium.url.GURL;

import java.util.List;

@NullMarked
public final class InterceptNavigationDelegateTabHelper implements TabObserver, UserData {
    private final TabImpl mTab;
    private @Nullable ExternalNavigationHandler mHandler;
    private @Nullable TabDelegateFactory mFactory;
    private boolean mTrackingNavigation;
    private long mTrackedChainId;
    private long mNavigationId;

    private InterceptNavigationDelegateTabHelper(TabImpl tab) {
        mTab = tab;
        mTab.getPageSession().setExternalNavigationInterceptor(this::shouldOverrideUrlLoading);
        mTab.addObserver(this);
    }

    public static void createForTab(Tab tab) {
        tab.getUserDataHost()
                .setUserData(
                        InterceptNavigationDelegateTabHelper.class,
                        new InterceptNavigationDelegateTabHelper((TabImpl) tab));
    }

    public static @Nullable InterceptNavigationDelegateTabHelper getFromTab(Tab tab) {
        var host = tab.getUserDataHost();
        return host == null ? null : host.getUserData(InterceptNavigationDelegateTabHelper.class);
    }

    public @Nullable ExternalNavigationHelper getExternalNavigationHelper() {
        return getHandler();
    }

    public boolean shouldReparentTab(GURL target) {
        var handler = getHandler();
        return handler != null
                && handler.willReparentTab(
                        target, mTab.isTabInPWA(), isInitialNavigation(), DeviceInfo.isDesktop());
    }

    private @Nullable ExternalNavigationHandler getHandler() {
        if (!canUseTab()) return null;
        var factory = mTab.getDelegateFactory();
        if (factory == null) return null;
        if (mFactory != factory) {
            invalidateDecision();
            mFactory = factory;
            mHandler = factory.createExternalNavigationHandler(mTab);
        }
        return mHandler;
    }

    private boolean canUseTab() {
        return !mTab.isDestroyed()
                && !mTab.isClosing()
                && mTab.isUserInteractable()
                && mTab.getWindowAndroid() != null;
    }

    private boolean isInitialNavigation() {
        String url = mTab.getPageSession().getLastCommittedPageUrl();
        return url == null || url.isEmpty() || "about:blank".equals(url);
    }

    private boolean shouldOverrideUrlLoading(PageExternalNavigation request) {
        var url = new GURL(request.url());
        if (!url.isValid() || !isNavigationEligible(url)) return false;
        var handler = getHandler();
        if (handler == null) return false;

        boolean initialNavigation = isInitialNavigation();
        var redirects = RedirectHandlerTabHelper.getOrCreateHandlerFor(mTab);
        var history = mTab.getNavigationHistory();
        int previousIndex = history == null ? -1 : history.currentIndex();
        Integer browserTransition = request.browserTransition();
        int transition = browserTransition == null ? PageTransition.LINK : browserTransition;
        boolean rendererInitiated = browserTransition == null;
        boolean continuingRedirect =
                request.redirect()
                        && mTrackingNavigation
                        && mTrackedChainId == request.navigationChainId()
                        && redirects.isOnNavigation();
        if (!continuingRedirect) {
            if (mTrackingNavigation || browserTransition == null) redirects.clear();
            redirects.updateNewUrlLoading(
                    transition,
                    false,
                    request.hasUserGesture(),
                    previousIndex,
                    initialNavigation,
                    rendererInitiated);
        }
        if (request.redirect()) {
            redirects.updateNewUrlLoading(
                    transition,
                    true,
                    request.hasUserGesture(),
                    previousIndex,
                    initialNavigation,
                    rendererInitiated);
        }
        mTrackingNavigation = true;
        mTrackedChainId = request.navigationChainId();

        long navigationId = invalidateDecision();
        var params =
                new ExternalNavigationParams.Builder(
                                url, mTab.isIncognitoBranded(), null, transition, request.redirect())
                        .setIsMainFrame(true)
                        .setHasUserGesture(request.hasUserGesture())
                        .setIsRendererInitiated(rendererInitiated)
                        .setRedirectHandler(redirects)
                        .setIsInitialNavigationInFrame(initialNavigation)
                        .setOpenInNewTab(initialNavigation)
                        .setIsTabInPWA(mTab.isTabInPWA())
                        .setIsTabInBrowser(mTab.isTabInBrowser())
                        .setIsTabInPopup(mTab.isTabInPopup())
                        .setIsInDesktopWindowingMode(DeviceInfo.isDesktop())
                        .setNavigationId(navigationId)
                        .setAsyncActionTakenCallback(result -> onAsyncResult(navigationId, result))
                        .build();
        var result = handler.shouldOverrideUrlLoading(params);
        switch (result.getResultType()) {
            case OverrideUrlLoadingResultType.OVERRIDE_WITH_NAVIGATE_TAB ->
                    navigateAfterIntercept(navigationId, result.getTargetUrl());
            case OverrideUrlLoadingResultType.OVERRIDE_WITH_EXTERNAL_INTENT ->
                    maybeCloseEmptyTab(navigationId);
            case OverrideUrlLoadingResultType.OVERRIDE_WITH_ASYNC_ACTION,
                    OverrideUrlLoadingResultType.OVERRIDE_CLOSING_AFTER_AUTH -> {}
            case OverrideUrlLoadingResultType.OVERRIDE_WITH_REPARENT_TO_BROWSER -> {
                postForChain(
                        request.navigationChainId(),
                        () -> {
                            var intent = new Intent().setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            ReparentingTask.from(mTab).begin(mTab.getContext(), intent, null, null);
                        });
                return false;
            }
            case OverrideUrlLoadingResultType.OVERRIDE_WITH_REPARENT_TO_NEW_WINDOW -> {
                postForChain(
                        request.navigationChainId(),
                        () ->
                                MultiInstanceOrchestratorFactory.getInstance()
                                        .moveTabsToNewWindow(
                                                ContextUtils.activityFromContext(mTab.getContext()),
                                                List.of(mTab),
                                                null,
                                                NewWindowAppSource.EXTERNAL_NAVIGATION));
                return false;
            }
            case OverrideUrlLoadingResultType.OVERRIDE_WITH_REPARENT_TO_SAME_PWA -> {
                postForChain(request.navigationChainId(), handler::reparentTabToSamePwa);
                return false;
            }
            default -> {
                return false;
            }
        }
        mTrackingNavigation = false;
        return true;
    }

    private static boolean isNavigationEligible(GURL url) {
        return switch (url.getScheme()) {
            case "file", "content", "chrome", "chrome-native", "chrome-untrusted" -> false;
            default -> true;
        };
    }

    private void onAsyncResult(long navigationId, AsyncActionTakenParams result) {
        if (navigationId != mNavigationId) return;
        switch (result.actionType) {
            case AsyncActionTakenParams.AsyncActionTakenType.NAVIGATE ->
                    navigateAfterIntercept(navigationId, result.targetUrl);
            case AsyncActionTakenParams.AsyncActionTakenType.EXTERNAL_INTENT_LAUNCHED -> {
                if (result.canCloseTab) maybeCloseEmptyTab(navigationId);
            }
            default -> {}
        }
    }

    private void navigateAfterIntercept(long navigationId, @Nullable GURL target) {
        if (target == null || !UrlUtilities.isHttpOrHttps(target)) return;
        postForNavigation(
                navigationId,
                () -> {
                    var params = new LoadUrlParams(target, PageTransition.LINK);
                    params.setIsRendererInitiated(true);
                    mTab.loadUrl(params);
                });
    }

    private void maybeCloseEmptyTab(long navigationId) {
        if (isInitialNavigation()) postForNavigation(navigationId, mTab::onPageWindowCloseRequested);
    }

    private void postForNavigation(long navigationId, Runnable action) {
        ThreadUtils.getUiThreadHandler()
                .post(
                        () -> {
                            if (navigationId == mNavigationId && canUseTab()) action.run();
                        });
    }

    private void postForChain(long chainId, Runnable action) {
        ThreadUtils.getUiThreadHandler()
                .post(
                        () -> {
                            if (mTrackingNavigation && chainId == mTrackedChainId && canUseTab()) {
                                action.run();
                            }
                        });
    }

    private long invalidateDecision() {
        long id = ++mNavigationId;
        if (mHandler != null) mHandler.onNavigationStarted(id);
        return id;
    }

    @Override
    public void onPageLoadStarted(Tab tab, GURL url) {
        invalidateDecision();
    }

    @Override
    public void onPrimaryNavigationFinished(Tab tab, TabNavigation navigation) {
        if (!navigation.committed()) return;
        mTrackingNavigation = false;
        invalidateDecision();
    }

    @Override
    public void onContentChanged(Tab tab) {
        mTab.getPageSession().setExternalNavigationInterceptor(this::shouldOverrideUrlLoading);
        mTrackingNavigation = false;
        invalidateDecision();
    }

    @Override
    public void onHidden(Tab tab, @TabHidingType int type) {
        mTrackingNavigation = false;
        invalidateDecision();
    }

    @Override
    public void onActivityAttachmentChanged(Tab tab, @Nullable WindowAndroid window) {
        mTrackingNavigation = false;
        invalidateDecision();
    }

    @Override
    public void onClosingStateChanged(Tab tab, boolean closing) {
        if (closing) invalidateDecision();
    }

    @Override
    public void onDestroyed(Tab tab) {
        invalidateDecision();
    }

    @Override
    public void destroy() {
        mTab.removeObserver(this);
        invalidateDecision();
        mHandler = null;
        mFactory = null;
    }
}

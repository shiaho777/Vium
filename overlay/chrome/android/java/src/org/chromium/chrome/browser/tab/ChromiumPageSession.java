package org.chromium.chrome.browser.tab;

import static org.chromium.build.NullUtil.assumeNonNull;

import android.view.View;

import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.content.WebContentsFactory;
import org.chromium.chrome.browser.engine.ChromiumNavigationRequest;
import org.chromium.chrome.browser.engine.DeferredNavigation;
import org.chromium.chrome.browser.engine.NavigationRequest;
import org.chromium.chrome.browser.engine.PageHistory;
import org.chromium.chrome.browser.engine.PageSession;
import org.chromium.chrome.browser.engine.PageUnloadRequest;
import org.chromium.chrome.browser.engine.PreparedPage;
import org.chromium.chrome.browser.engine.SavedPageState;
import org.chromium.components.embedder_support.util.UrlUtilities;
import org.chromium.components.find_in_page.FindSession;
import org.chromium.components.page_info.CertificateChainHelper;
import org.chromium.components.security_state.ConnectionMaliciousContentStatus;
import org.chromium.components.security_state.ConnectionSecurityLevel;
import org.chromium.components.security_state.SecurityStateModel;
import org.chromium.components.ukm.UkmRecorder;
import org.chromium.content_public.browser.LoadUrlParams;
import org.chromium.content_public.browser.NavigationController;
import org.chromium.content_public.browser.SelectionPopupController;
import org.chromium.content_public.browser.Visibility;
import org.chromium.content_public.browser.WebContents;
import org.chromium.ui.base.PageTransition;
import org.chromium.url.GURL;
import org.chromium.url.Origin;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

@NullMarked
final class ChromiumPageSession implements PageSession {
    private static final int REQUEST_DESKTOP = 0;
    private static final int REQUEST_MOBILE = 1;

    private final Tab mTab;
    private final Supplier<@Nullable View> mSurface;
    private final Consumer<WebContents> mAttachPage;

    ChromiumPageSession(
            Tab tab, Supplier<@Nullable View> surface, Consumer<WebContents> attachPage) {
        mTab = tab;
        mSurface = surface;
        mAttachPage = attachPage;
    }

    private final class ChromiumPreparedPage implements PreparedPage {
        private final WebContents mContents;
        private final @Nullable Consumer<GURL> mInitialLoad;

        ChromiumPreparedPage(WebContents contents, @Nullable Consumer<GURL> initialLoad) {
            mContents = contents;
            mInitialLoad = initialLoad;
        }

        @Override
        public void setViewportSize(int width, int height) {
            mContents.setSize(width, height);
        }

        @Override
        public void attach() {
            mAttachPage.accept(mContents);
        }

        @Override
        public void reportInitialLoad() {
            if (mInitialLoad != null && mContents.shouldShowLoadingUI()) {
                mInitialLoad.accept(mContents.getVisibleUrl());
            }
        }
    }

    PreparedPage prepareExistingPage(WebContents contents, Consumer<GURL> initialLoad) {
        return new ChromiumPreparedPage(contents, initialLoad);
    }

    @Override
    public PreparedPage prepareNewPage(boolean initiallyHidden, boolean initializeRenderer) {
        return new ChromiumPreparedPage(
                WebContentsFactory.createWebContents(
                        mTab.getProfile(), initiallyHidden, initializeRenderer),
                null);
    }

    @Override
    public @Nullable PreparedPage prepareRestoredPage(
            SavedPageState state, boolean initiallyHidden, boolean noRenderer) {
        if (!(state instanceof WebContentsState chromiumState)) return null;
        var contents =
                chromiumState.restoreWebContents(mTab.getProfile(), initiallyHidden, noRenderer);
        return contents == null ? null : new ChromiumPreparedPage(contents, null);
    }

    @Override
    public void navigate(NavigationRequest request) {
        mTab.loadUrl(ChromiumNavigationRequest.toLoadUrlParams(request));
    }

    @Override
    public DeferredNavigation deferNavigation(NavigationRequest request) {
        return new ChromiumDeferredNavigation(ChromiumNavigationRequest.toLoadUrlParams(request));
    }

    @Override
    public boolean loadRestoreFallback(String url) {
        var params = new LoadUrlParams(url, PageTransition.GENERATED);
        params.setIsRendererInitiated(true);
        params.setInitiatorOrigin(Origin.createOpaqueOrigin());
        mTab.loadUrl(params);
        return true;
    }

    @Override
    public void setVisibility(PageVisibility visibility) {
        var contents = mTab.getWebContents();
        if (contents == null) return;
        contents.updateWebContentsVisibility(
                switch (visibility) {
                    case HIDDEN -> Visibility.HIDDEN;
                    case OCCLUDED -> Visibility.OCCLUDED;
                    case VISIBLE -> Visibility.VISIBLE;
                });
    }

    @Override
    public boolean hasHostWindow() {
        var contents = mTab.getWebContents();
        return contents != null && contents.getTopLevelNativeWindow() != null;
    }

    @Override
    public boolean detachFromHostWindow() {
        var contents = mTab.getWebContents();
        if (contents == null) return false;
        contents.setTopLevelNativeWindow(null);
        return true;
    }

    @Override
    public void finishReparenting() {
        var contents = mTab.getWebContents();
        if (contents != null) TabNativeBridge.finishReparenting(contents);
    }

    @Override
    public @Nullable View getSurface() {
        return mSurface.get();
    }

    @Override
    public boolean hasPage() {
        return mTab.getWebContents() != null;
    }

    @Override
    public void clearSelection() {
        WebContents contents = mTab.getWebContents();
        if (contents != null) SelectionPopupController.fromWebContents(contents).clearSelection();
    }

    @Override
    public boolean supportsAutoDarkening() {
        return hasPage();
    }

    @Override
    public void refreshRenderingPreferences() {
        WebContents contents = mTab.getWebContents();
        if (contents != null) contents.notifyRendererPreferenceUpdate();
    }

    @Override
    public void recordAutoDarkeningChange(boolean enabled) {
        WebContents contents = mTab.getWebContents();
        if (!enabled && contents != null) {
            new UkmRecorder(contents, "Android.DarkTheme.AutoDarkMode")
                    .addBooleanMetric("DisabledByUser")
                    .record();
        }
    }

    @Override
    public boolean supportsDesktopSite() {
        return hasPage();
    }

    @Override
    public boolean isUsingDesktopUserAgent() {
        return TabUtils.isUsingDesktopUserAgent(mTab.getWebContents());
    }

    @Override
    public void setUseDesktopUserAgent(boolean desktop, boolean reloadOnChange) {
        WebContents contents = mTab.getWebContents();
        if (contents != null) {
            contents.getNavigationController()
                    .setUseDesktopUserAgent(desktop, reloadOnChange, true);
        }
    }

    @Override
    public void recordUserRequestedUserAgentChange(boolean desktop) {
        WebContents contents = mTab.getWebContents();
        if (contents != null) {
            new UkmRecorder(contents, "Android.UserRequestedUserAgentChange")
                    .addMetric("UserAgentType", desktop ? REQUEST_DESKTOP : REQUEST_MOBILE)
                    .record();
        }
    }

    @Override
    public boolean supportsFindInPage() {
        return hasPage();
    }

    @Override
    public @Nullable FindSession openFindSession() {
        var contents = mTab.getWebContents();
        return contents == null ? null : TabNativeBridge.openFindSession(contents);
    }

    @Override
    public void recordFindInPageFromMenu() {
        var contents = mTab.getWebContents();
        if (contents != null) {
            new UkmRecorder(contents, "MobileMenu.FindInPage")
                    .addBooleanMetric("HasOccurred")
                    .record();
        }
    }

    @Override
    public @Nullable String getPageTitle() {
        var contents = mTab.getWebContents();
        return contents == null ? null : contents.getTitle();
    }

    @Override
    public @ConnectionSecurityLevel int getSecurityLevel() {
        return SecurityStateModel.getSecurityLevelForWebContents(mTab.getWebContents());
    }

    @Override
    public @ConnectionMaliciousContentStatus int getMaliciousContentStatus() {
        return SecurityStateModel.getMaliciousContentStatusForWebContents(mTab.getWebContents());
    }

    @Override
    public boolean isHttpsOnlyModeUpgraded() {
        return SecurityStateModel.isHttpsOnlyModeUpgradedForWebContents(mTab.getWebContents());
    }

    @Override
    public byte @Nullable [][] getPageCertificateChain() {
        var contents = mTab.getWebContents();
        return contents == null ? null : CertificateChainHelper.getCertificateChain(contents);
    }

    @Override
    public @Nullable SavedPageState capturePageState(
            @Nullable DeferredNavigation pendingNavigation) {
        var pendingParams =
                pendingNavigation == null
                        ? null
                        : ((ChromiumDeferredNavigation) pendingNavigation).params();
        return WebContentsState.capture(mTab, pendingParams);
    }

    @Override
    public @Nullable SavedPageState appendPendingNavigation(
            SavedPageState state, DeferredNavigation navigation, @Nullable String title) {
        if (!(state instanceof WebContentsState chromiumState)) return null;
        return chromiumState.appendPendingNavigation(
                mTab.getProfile(), title, ((ChromiumDeferredNavigation) navigation).params(), true);
    }

    @Override
    public void loadPendingNavigation(DeferredNavigation navigation) {
        mTab.loadUrl(((ChromiumDeferredNavigation) navigation).params());
    }

    @Override
    public int getPageThemeColorForPersistence() {
        WebContents webContents = mTab.getWebContents();
        return webContents == null ? mTab.getThemeColor() : webContents.getThemeColor();
    }

    @Override
    public @Nullable String getLastCommittedPageUrl() {
        var controller = getNavigationController();
        if (controller == null) return null;
        var entry = controller.getEntryAtIndex(controller.getLastCommittedEntryIndex());
        return entry == null ? null : entry.getUrl().getSpec();
    }

    @Override
    public @Nullable String getBrowserPageValue(String key) {
        var controller = getNavigationController();
        return controller == null
                ? null
                : controller.getEntryExtraData(controller.getLastCommittedEntryIndex(), key);
    }

    @Override
    public void setBrowserPageValue(String key, String value) {
        var controller = getNavigationController();
        if (controller != null) {
            controller.setEntryExtraData(controller.getLastCommittedEntryIndex(), key, value);
        }
    }

    @Override
    public @Nullable PageHistory getNavigationHistory() {
        var controller = getNavigationController();
        if (controller == null) return null;
        var history = controller.getNavigationHistory();
        if (history == null) return null;

        int entryCount = history.getEntryCount();
        List<String> urls = new ArrayList<>(entryCount);
        for (int i = 0; i < entryCount; i++) {
            urls.add(history.getEntryAtIndex(i).getUrl().getSpec());
        }
        return new PageHistory(history.getCurrentEntryIndex(), urls);
    }

    @Override
    public @Nullable String getPreviousNavigationUrl() {
        var controller = getNavigationController();
        if (controller == null || !controller.canGoBack()) return null;
        var history = controller.getDirectedNavigationHistory(false, 1);
        if (history == null || history.getEntryCount() == 0) return null;
        return history.getEntryAtIndex(0).getUrl().getSpec();
    }

    @Override
    public void copyNavigationHistoryFrom(PageSession source) {
        var from = assumeNonNull(((ChromiumPageSession) source).getNavigationController());
        assumeNonNull(getNavigationController()).copyStateFrom(from);
    }

    @Override
    public boolean hasPendingNonNtpNavigation() {
        var controller = getNavigationController();
        if (controller == null) return false;
        var pendingEntry = controller.getPendingEntry();
        return pendingEntry != null && !UrlUtilities.isNtpUrl(pendingEntry.getUrl());
    }

    @Override
    public void goToNavigationIndex(int index) {
        var controller = getNavigationController();
        if (controller != null) controller.goToNavigationIndex(index);
    }

    @Override
    public @Nullable PageUnloadRequest getBeforeUnloadRequest() {
        WebContents webContents = mTab.getWebContents();
        if (webContents == null || !webContents.needToFireBeforeUnload()) return null;

        return new PageUnloadRequest() {
            @Override
            public void suppressAutomaticClose() {
                TabWebContentsDelegateAndroidImpl.setSuppressBeforeUnloadAutoClose(
                        webContents, true);
            }

            @Override
            public void dispatch() {
                webContents.dispatchBeforeUnload(false);
            }

            @Override
            public boolean isCurrent() {
                return mTab.getWebContents() == webContents;
            }
        };
    }

    @Override
    public boolean needsReload() {
        var controller = getNavigationController();
        return controller != null && controller.needsReload();
    }

    @Override
    public void markNeedsReload() {
        assumeNonNull(getNavigationController()).setNeedsReload();
    }

    @Override
    public void loadIfNecessary() {
        var controller = getNavigationController();
        if (controller != null) controller.loadIfNecessary();
    }

    @Override
    public void discard(Runnable onDiscarded) {
        var contents = mTab.getWebContents();
        if (contents != null) contents.discard(onDiscarded);
    }

    @Override
    public void reload(boolean bypassCache) {
        var controller = getNavigationController();
        if (controller == null) return;
        if (bypassCache) {
            controller.reloadBypassingCache(true);
        } else {
            controller.reload(true);
        }
    }

    @Override
    public void stopLoading() {
        var webContents = mTab.getWebContents();
        if (webContents != null) webContents.stop();
    }

    @Override
    public float getLoadProgress() {
        return assumeNonNull(mTab.getWebContents()).getLoadProgress();
    }

    @Override
    public boolean canGoBack() {
        var controller = getNavigationController();
        return controller != null && controller.canGoBack();
    }

    @Override
    public boolean canGoForward() {
        var controller = getNavigationController();
        return controller != null && controller.canGoForward();
    }

    @Override
    public void goBack() {
        var controller = getNavigationController();
        if (controller != null) controller.goBack();
    }

    @Override
    public void goForward() {
        var controller = getNavigationController();
        if (controller != null) controller.goForward();
    }

    private @Nullable NavigationController getNavigationController() {
        var webContents = mTab.getWebContents();
        return webContents == null ? null : webContents.getNavigationController();
    }

    @NativeMethods
    interface Natives {
        void finishReparenting(@JniType("content::WebContents*") WebContents contents);
    }
}

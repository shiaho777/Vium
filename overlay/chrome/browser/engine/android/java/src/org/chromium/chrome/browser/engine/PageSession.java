package org.chromium.chrome.browser.engine;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.print.PrintDocumentAdapter;
import android.view.View;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.components.find_in_page.FindSession;
import org.chromium.components.security_state.ConnectionMaliciousContentStatus;
import org.chromium.components.security_state.ConnectionSecurityLevel;

import java.io.File;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

@NullMarked
public interface PageSession extends AutoCloseable {
    enum PageVisibility {
        HIDDEN,
        OCCLUDED,
        VISIBLE
    }

    record DiscardState(PageVisibility visibility, long visibilityChangedAtMillis, boolean discarded) {}

    record VerticalScrollPosition(int offset, int maximum) {}

    default @Nullable VerticalScrollPosition getVerticalScrollPosition() {
        return null;
    }

    interface InteractionTracker {
        boolean hadUserInteraction();

        boolean hadFormInteractionInCurrentPage();

        boolean hadFormInteractionInSession();

        void reset();
    }

    default @Nullable InteractionTracker startInteractionTracking() {
        return null;
    }

    default @Nullable DiscardState getDiscardState() {
        return null;
    }

    PreparedPage prepareNewPage(boolean initiallyHidden, boolean initializeRenderer);

    default @Nullable PageSessionFactory getPreviewTabFactory(PageLoadObserver preview) {
        return null;
    }

    @Nullable PreparedPage prepareRestoredPage(
            SavedPageState state, boolean initiallyHidden, boolean noRenderer);

    default @Nullable PreparedPage prepareRestoredPageForNavigation(
            SavedPageState state, boolean initiallyHidden, NavigationRequest request) {
        return null;
    }

    void navigate(NavigationRequest request);

    default boolean canNavigate(NavigationRequest request) {
        return true;
    }

    default void setExternalNavigationInterceptor(Predicate<PageExternalNavigation> interceptor) {}

    default void setBrowserPageResolver(
            Predicate<String> resolver, Predicate<String> isNewTabPage) {}

    default void setBrowserPageTitle(String url, String title) {}

    default void clearSelection() {}

    default void setSelectionLinkAction(int menuId, String label, Predicate<String> allowed, Runnable action) {}

    default void requestTextFragmentSelector(Consumer<@Nullable String> callback) {
        callback.accept(null);
    }

    default void evaluateReaderScript(
            String expectedUrl, String script, Consumer<@Nullable String> onResult) {
        evaluatePageScript(expectedUrl, script, onResult);
    }

    default void evaluatePageScript(
            String expectedUrl, String script, Consumer<@Nullable String> onResult) {
        onResult.accept(null);
    }

    default boolean openReaderPage(
            String sourceUrl,
            String shell,
            String articleScript,
            Consumer<Float> onFontScaleChanged,
            Runnable onShown,
            Runnable onClosed) {
        return false;
    }

    default boolean isShowingReaderPage() {
        return false;
    }

    default void updateReaderPage(String script) {}

    default boolean hasCommittedCertificateError() {
        return false;
    }

    default @Nullable String getLastCommittedPageUrl() {
        return null;
    }

    default @Nullable String getBrowserPageValue(String key) {
        return null;
    }

    default void setBrowserPageValue(String key, String value) {}

    default boolean canSaveOfflinePage() {
        return false;
    }

    default boolean canSaveRecentOfflinePage() {
        return false;
    }

    default void saveOfflinePage(File archive, String expectedUrl, Consumer<Boolean> onComplete) {
        onComplete.accept(false);
    }

    default @Nullable OfflineArchiveView createOfflineArchiveView(
            Context context, Uri uri, Consumer<String> openLink, Runnable onLoadFailed) {
        return null;
    }

    default @Nullable OfflineErrorView showOfflineError(
            String failedUrl,
            String html,
            int highScore,
            BiConsumer<OfflineErrorView, OfflineErrorView.Action> onAction,
            IntConsumer onHighScoreChanged) {
        return showOfflineError(failedUrl, html, highScore, onAction, onHighScoreChanged, () -> {});
    }

    default @Nullable OfflineErrorView showOfflineError(
            String failedUrl,
            String html,
            int highScore,
            BiConsumer<OfflineErrorView, OfflineErrorView.Action> onAction,
            IntConsumer onHighScoreChanged,
            Runnable onReady) {
        return null;
    }

    record OfflineDocument(String url, Uri uri, Uri playbackUri, String title, long createdMillis) {}

    default boolean isCurrentOfflineFailure(String url, long failureId) {
        return false;
    }

    default boolean showOfflineFallback(
            OfflineDocument document, long failureId, Runnable onLoadFailed) {
        return false;
    }

    default @Nullable OfflineDocument getActiveOfflineDocument() {
        return null;
    }

    default @Nullable String getUserAgentForExplicitDownload() {
        return null;
    }

    default PageDownloadRequest.@Nullable RequestCookies getCookiesForExplicitDownload(String url) {
        return null;
    }

    default void setSafeBrowsingEnabled(boolean enabled) {}

    default void setThirdPartyCookiePolicy(Predicate<String> acceptsThirdPartyCookies) {}

    default @Nullable Bitmap captureThumbnail(float scale) {
        return null;
    }

    default boolean canPrintPage() {
        return false;
    }

    default boolean printPage(String documentName, Predicate<PrintDocumentAdapter> submit) {
        return false;
    }

    DeferredNavigation deferNavigation(NavigationRequest request);

    boolean loadRestoreFallback(String url);

    void setVisibility(PageVisibility visibility);

    default boolean dispatchesPageKeyEvents() {
        return false;
    }

    default boolean supportsAudioMuting() {
        return false;
    }

    default boolean isAudioMuted() {
        return false;
    }

    default void setBrowserPageAudioMuted(boolean muted) {}

    default void setSiteAudioMuted(String url, boolean muted) {}

    default boolean exitPageFullscreen() {
        return false;
    }

    default @Nullable View getPageFullscreenSurface() {
        return null;
    }

    default boolean usesViewDrivenBrowserControls() {
        return false;
    }

    boolean hasHostWindow();

    boolean detachFromHostWindow();

    void finishReparenting();

    default void setWindowContext(Context context) {}

    @Nullable View getSurface();

    boolean hasPage();

    default boolean supportsDesktopSite() {
        return false;
    }

    default boolean isUsingDesktopUserAgent() {
        return false;
    }

    default void setUseDesktopUserAgent(boolean desktop, boolean reloadOnChange) {}

    default void setDesktopSitePolicy(Predicate<String> policy) {}

    default void recordUserRequestedUserAgentChange(boolean desktop) {}

    default boolean supportsAutoDarkening() {
        return false;
    }

    default void setAutoDarkeningPolicy(Predicate<String> policy) {}

    default void setPageContentPolicy(Predicate<String> javaScriptAllowed,
            Predicate<String> automaticPopupsAllowed) {}

    default void setCredentialUiVisible(boolean visible) {}

    default boolean reserveMessageSpace(android.graphics.@Nullable Rect bounds) {
        return false;
    }

    default void setCredentialDelegate(@Nullable PageCredentialDelegate delegate) {}

    default void setAutofillDelegate(@Nullable PageAutofillDelegate delegate) {}

    default boolean supportsPaymentRequest() {
        return false;
    }

    default void setPaymentInstrumentQueriesEnabled(boolean enabled) {}

    default boolean supportsPageZoom() {
        return false;
    }

    default @Nullable String getPageZoomHost() {
        return null;
    }

    default void setPageZoomPolicy(ToDoubleFunction<String> scaleForHost) {}

    default void refreshPageZoom() {}

    default void refreshRenderingPreferences() {}

    default void recordAutoDarkeningChange(boolean enabled) {}

    default boolean supportsFindInPage() {
        return false;
    }

    default @Nullable FindSession openFindSession() {
        return null;
    }

    default void recordFindInPageFromMenu() {}

    @Nullable String getPageTitle();

    default @Nullable Bitmap getPageFavicon() {
        return null;
    }

    @ConnectionSecurityLevel
    int getSecurityLevel();

    @ConnectionMaliciousContentStatus
    int getMaliciousContentStatus();

    boolean isHttpsOnlyModeUpgraded();

    byte @Nullable [][] getPageCertificateChain();

    default @Nullable PagePermissionSettings getPagePermissionSettings() {
        return null;
    }

    default void setProtectedMediaIdentifierPolicy(BooleanSupplier policy) {}

    default boolean resetPagePermissionSettings(String origin) {
        return false;
    }

    default boolean revokePageOneTimePermission(String origin, PagePermissionRequest.Kind kind) {
        return false;
    }

    @Nullable SavedPageState capturePageState(@Nullable DeferredNavigation pendingNavigation);

    default @Nullable SavedPageState createUrlRestoreState(String url) {
        return null;
    }

    @Nullable SavedPageState appendPendingNavigation(
            SavedPageState state, DeferredNavigation navigation, @Nullable String title);

    void loadPendingNavigation(DeferredNavigation navigation);

    int getPageThemeColorForPersistence();

    @Nullable PageHistory getNavigationHistory();

    @Nullable String getPreviousNavigationUrl();

    void copyNavigationHistoryFrom(PageSession source);

    boolean hasPendingNonNtpNavigation();

    void goToNavigationIndex(int index);

    @Nullable PageUnloadRequest getBeforeUnloadRequest();

    boolean needsReload();

    void markNeedsReload();

    void loadIfNecessary();

    void discard(Runnable onDiscarded);

    void reload(boolean bypassCache);

    void stopLoading();

    float getLoadProgress();

    boolean canGoBack();

    boolean canGoForward();

    void goBack();

    void goForward();

    @Override
    default void close() {}
}

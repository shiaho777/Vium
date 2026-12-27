package org.chromium.chrome.browser.download;

import android.content.Context;
import android.net.Uri;

import org.chromium.base.Callback;
import org.chromium.base.SysUtils;
import org.chromium.base.ThreadUtils;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.bookmarks.BookmarkModel;
import org.chromium.chrome.browser.download.items.OfflineArchiveProvider;
import org.chromium.chrome.browser.download.items.OfflineContentAggregatorFactory;
import org.chromium.chrome.browser.download.items.PageArchiveStore;
import org.chromium.chrome.browser.engine.OfflineErrorView;
import org.chromium.chrome.browser.engine.PageSession;
import org.chromium.chrome.browser.engine.ViumOfflineErrorHtml;
import org.chromium.chrome.browser.feature_engagement.TrackerFactory;
import org.chromium.chrome.browser.flags.ChromeFeatureList;
import org.chromium.chrome.browser.offlinepages.OfflinePageUtils;
import org.chromium.chrome.browser.preferences.Pref;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileResolver;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.components.bookmarks.BookmarkId;
import org.chromium.components.embedder_support.util.UrlUtilities;
import org.chromium.components.feature_engagement.EventConstants;
import org.chromium.components.url_formatter.UrlFormatter;
import org.chromium.components.user_prefs.UserPrefs;
import org.chromium.content_public.browser.LoadUrlParams;
import org.chromium.ui.base.DeviceFormFactor;
import org.chromium.ui.base.PageTransition;
import org.chromium.ui.base.WindowAndroid;
import org.chromium.ui.widget.Toast;
import org.chromium.url.GURL;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@NullMarked
public final class OfflinePageDownloadBackend {
    private static final Map<ArchiveKey, Integer> sCapturesInProgress = new HashMap<>();
    private static final Map<Tab, Object> sRecentTabCaptures = new HashMap<>();
    private static long sArchiveVersion;

    private OfflinePageDownloadBackend() {}

    public static void initializeNotifications() {
        OfflinePageRequestQueue.getInstance().reschedulePendingRequests();
    }

    public static Runnable observeBookmarkArchives(Context context, @Nullable Profile profile) {
        return OfflinePageUtils.observeBookmarkArchives(context, profile);
    }

    public static void prepareArchiveIntent(
            Context context, Profile profile, String url, Callback<@Nullable LoadUrlParams> callback) {
        PageArchiveStore.importArchive(
                context,
                Uri.parse(url),
                profile.getBaseName(),
                uri -> callback.onResult(
                        uri == null ? null : new LoadUrlParams(
                                uri.toString(), PageTransition.LINK | PageTransition.FROM_API)));
    }

    public static boolean showsDownloadButtonOnErrorPage(Tab tab) {
        return false;
    }

    public static void onPageLoadFailedOffline(Tab tab, String url, long failureId) {
        Profile profile = tab.getProfile();
        if (!profile.isLocalProfile() || tab.isClosing() || tab.isDestroyed()) return;
        if (profile.isOffTheRecord() || !canSaveUrl(url)) {
            showOfflineError(tab, url);
            return;
        }
        var lookup = new OfflineLookup(tab, tab.getPageSession(), url, failureId);
        var application = tab.getContext().getApplicationContext();
        int tabId = tab.getId();
        PostTask.postTask(
                TaskTraits.USER_VISIBLE_MAY_BLOCK,
                () -> {
                    var copies = PageArchiveStore.findOfflineCopies(
                            application, profile.getBaseName(), url, tabId);
                    PostTask.postTask(TaskTraits.UI_DEFAULT, () -> lookup.openNext(copies, 0));
                });
    }

    private record OfflineLookup(Tab tab, PageSession session, String url, long failureId) {
        private boolean isCurrent() {
            return !tab.isClosing() && !tab.isDestroyed() && tab.getPageSession() == session
                    && session.isCurrentOfflineFailure(url, failureId);
        }

        private void openNext(List<PageArchiveStore.OfflineCandidate> copies, int start) {
            if (!isCurrent()) return;
            for (int index = start; index < copies.size(); index++) {
                var copy = copies.get(index);
                if (copy.bookmarkId() != null) {
                    var id = BookmarkId.getBookmarkIdFromString(copy.bookmarkId());
                    var model = BookmarkModel.getForProfile(tab.getProfile());
                    if (!model.isBookmarkModelLoaded()) {
                        int bookmarkIndex = index;
                        model.finishLoadingBookmarkModel(() -> openNext(copies, bookmarkIndex));
                        return;
                    }
                    if (!OfflinePageUtils.matchesBookmarkUrl(model, id, url)) continue;
                }
                int next = index + 1;
                var doc = new PageSession.OfflineDocument(
                        url, copy.uri(), OfflineArchiveProvider.getPlaybackUri(tab.getContext(), copy.uri()),
                        copy.title(), copy.createdMillis());
                if (session.showOfflineFallback(doc, failureId, () -> openNext(copies, next))) {
                    return;
                }
                if (!isCurrent()) return;
            }
            showOfflineError(tab, url);
        }
    }

    private static void showOfflineError(Tab tab, String url) {
        Profile profile = tab.getProfile();
        boolean canSave = canSaveFailedPage(tab, url);
        boolean autoFetch = ChromeFeatureList.sOfflineAutoFetch.isEnabled();
        var prefs = UserPrefs.get(profile.getOriginalProfile());
        boolean allowDinosaur = prefs.getBoolean(Pref.ALLOW_DINOSAUR_EASTER_EGG);
        int highScore =
                profile.isOffTheRecord() ? 0 : prefs.getInteger(Pref.NETWORK_EASTER_EGG_HIGH_SCORE);
        String html =
                ViumOfflineErrorHtml.create(
                        url, profile.isOffTheRecord(), canSave, autoFetch, allowDinosaur);
        var page = tab.getPageSession()
                .showOfflineError(
                        url,
                        html,
                        highScore,
                        (view, action) -> onOfflineErrorAction(tab, url, view, action),
                        score -> {
                            if (profile.isOffTheRecord()
                                    || !prefs.getBoolean(Pref.ALLOW_DINOSAUR_EASTER_EGG)) return;
                            if (score == 0
                                    || score > prefs.getInteger(Pref.NETWORK_EASTER_EGG_HIGH_SCORE)) {
                                prefs.setInteger(Pref.NETWORK_EASTER_EGG_HIGH_SCORE, score);
                            }
                        },
                        () -> {
                            var window = tab.getWindowAndroid();
                            if (canSave && !autoFetch && window != null
                                    && !DeviceFormFactor.isWindowOnTablet(window)
                                    && canSaveFailedPage(tab, url)) {
                                TrackerFactory.getTrackerForProfile(profile)
                                        .notifyEvent(EventConstants.USER_HAS_SEEN_DINO);
                            }
                        });
        if (canSave && autoFetch) {
            var queue = OfflinePageRequestQueue.getInstance();
            queue.onTabChanged(profile, tab.getId(), url);
            requestAutoFetch(tab, url, false, page);
        }
    }

    private static boolean canSaveFailedPage(Tab tab, String url) {
        Profile profile = tab.getProfile();
        return profile.isLocalProfile()
                && !profile.isOffTheRecord()
                && !tab.isDestroyed()
                && !tab.isClosing()
                && !DownloadUtils.isDownloadRestrictedByPolicy(profile)
                && canSaveUrl(url);
    }

    private static void onOfflineErrorAction(
            Tab tab, String url, OfflineErrorView view, OfflineErrorView.Action action) {
        if (action != OfflineErrorView.Action.CANCEL_SAVE && !canSaveFailedPage(tab, url)) {
            view.updateAutoFetchState(false, false);
            return;
        }
        switch (action) {
            case SAVE_FOR_LATER -> requestAutoFetch(tab, url, true, view);
            case CANCEL_SAVE -> OfflinePageRequestQueue.getInstance()
                    .cancelAutoFetch(tab.getProfile(), url);
            case DOWNLOAD -> prepare(tab.getContext(), tab.getProfile(), tab, url, false);
        }
    }

    private static void requestAutoFetch(
            Tab tab, String url, boolean userRequested, @Nullable OfflineErrorView page) {
        OfflinePageRequestQueue.getInstance().enqueueAutoFetch(
                tab.getProfile(), tab.getId(), url, userRequested, result -> {
                    if (page == null) return;
                    boolean scheduled =
                            result == OfflinePageRequestQueue.AutoFetchResult.SCHEDULED
                                    || result == OfflinePageRequestQueue.AutoFetchResult.ALREADY_SCHEDULED;
                    page.updateAutoFetchState(
                            scheduled, result != OfflinePageRequestQueue.AutoFetchResult.FAILED);
                });
    }

    public static void onNavigationCommitted(Tab tab, String url) {
        Profile profile = tab.getProfile();
        if (profile.isLocalProfile() && !profile.isOffTheRecord()) {
            OfflinePageRequestQueue.getInstance().onTabChanged(profile, tab.getId(), url);
        }
    }

    public static void onPageLoadFinished(Tab tab, String url) {
        Profile profile = tab.getProfile();
        if (profile.isLocalProfile() && !profile.isOffTheRecord() && canSaveUrl(url)) {
            if (tab.getPageSession().canSaveOfflinePage()) forgetRecentTabArchive(tab);
            OfflinePageRequestQueue.getInstance().cancelAutoFetch(profile, url);
        }
    }

    public static void onTabHidden(Tab tab) {
        Profile profile = tab.getProfile();
        var session = tab.getPageSession();
        if (!profile.isLocalProfile()
                || profile.isOffTheRecord()
                || tab.isNativePage()
                || tab.isClosing()
                || tab.isDestroyed()
                || tab.isCustomTab()
                || SysUtils.isLowEndDevice()
                || !canSavePage(tab.getUrl())
                || !session.canSaveRecentOfflinePage()
                || DownloadUtils.isDownloadRestrictedByPolicy(profile)) {
            return;
        }
        Object capture = new Object();
        if (sRecentTabCaptures.putIfAbsent(tab, capture) != null) return;
        PageArchiveStore.saveRecentTab(
                tab.getContext().getApplicationContext(),
                session,
                profile.getBaseName(),
                tab.getId(),
                tab.getTitle(),
                tab.getUrl().getSpec(),
                () -> sRecentTabCaptures.get(tab) == capture
                        && !tab.isDestroyed()
                        && !tab.isClosing()
                        && !DownloadUtils.isDownloadRestrictedByPolicy(profile),
                unused -> sRecentTabCaptures.remove(tab, capture));
    }

    public static void onTabClosureCommitted(Tab tab) {
        forgetRecentTabArchive(tab);
    }

    private static void forgetRecentTabArchive(Tab tab) {
        sRecentTabCaptures.remove(tab);
        PageArchiveStore.removeRecentTabArchive(
                tab.getContext().getApplicationContext(), tab.getProfile().getBaseName(), tab.getId());
    }

    public static void onTabClosed(Tab tab) {
        sRecentTabCaptures.remove(tab);
        Profile profile = tab.getProfile();
        if (profile.isLocalProfile() && !profile.isOffTheRecord()) {
            OfflinePageRequestQueue.getInstance().onTabChanged(profile, tab.getId(), null);
        }
    }

    public static boolean canSavePage(GURL url) {
        return url.isValid()
                && UrlUtilities.isHttpOrHttps(url)
                && Uri.parse(url.getSpec()).getEncodedUserInfo() == null;
    }

    static boolean canSaveUrl(String url) {
        return canSavePage(new GURL(url));
    }

    public static void saveSuggestion(
            Context context, Profile profile, @Nullable Tab tab, String url) {
        GURL target = new GURL(url);
        if (!canSavePage(target)) return;
        prepare(context, profile, tab, target.getSpec(), false);
    }

    static boolean download(Context context, Tab tab, boolean fromAppMenu) {
        if (!DownloadUtils.isAllowedToDownloadPage(tab)) return false;
        return prepare(context, tab.getProfile(), tab, tab.getUrl().getSpec(), true);
    }

    private static boolean prepare(
            Context context, Profile profile, @Nullable Tab tab, String url, boolean displayedPage) {
        ThreadUtils.checkUiThread();
        var request =
                new ArchiveRequest(
                        context.getApplicationContext(),
                        profile,
                        tab,
                        tab == null ? null : tab.getWindowAndroid(),
                        tab == null ? null : tab.getPageSession(),
                        tab == null ? null : tab.getUrl(),
                        url,
                        displayedPage);
        if (!request.isCurrent()) return false;
        if (tab == null) {
            request.startCapture();
        } else {
            request.checkDuplicate();
        }
        return true;
    }

    private record ArchiveKey(String profileName, String url) {}

    private record ArchiveRequest(
            Context application,
            Profile profile,
            @Nullable Tab tab,
            @Nullable WindowAndroid window,
            @Nullable PageSession session,
            @Nullable GURL sourceUrl,
            String url,
            boolean displayedPage) {
        boolean isCurrent() {
            if (!profile.isLocalProfile()
                    || profile.isOffTheRecord()
                    || DownloadUtils.isDownloadRestrictedByPolicy(profile)) {
                return false;
            }
            if (tab == null) return true;
            return !tab.isDestroyed()
                    && !tab.isClosing()
                    && tab.isUserInteractable()
                    && tab.getProfile() == profile
                    && tab.getWindowAndroid() == window
                    && tab.getPageSession() == session
                    && tab.getUrl().equals(sourceUrl)
                    && (!displayedPage || canDownload(tab));
        }

        private ArchiveKey key() {
            return new ArchiveKey(profile.getBaseName(), PageArchiveStore.withoutFragment(url));
        }

        void checkDuplicate() {
            long version = sArchiveVersion;
            var key = key();
            String profileToken = new ProfileResolver().tokenize(profile);
            PostTask.postTask(
                    TaskTraits.USER_VISIBLE_MAY_BLOCK,
                    () -> {
                        boolean queued = OfflinePageRequestQueue.getInstance()
                                .hasPendingRequest(profileToken, key.url());
                        var archives =
                                PageArchiveStore.readProfileArchives(application, key.profileName());
                        PostTask.postTask(
                                TaskTraits.UI_DEFAULT,
                                () -> onLookupComplete(version, key, archives, queued));
                    });
        }

        private void onLookupComplete(
                long version, ArchiveKey key, @Nullable Map<String, Uri> archives, boolean queued) {
            if (!isCurrent()) return;
            if (version != sArchiveVersion) {
                checkDuplicate();
                return;
            }
            if (archives == null) {
                showResult(application, false);
                return;
            }
            Uri existing = archives.get(key.url());
            boolean pending = queued || sCapturesInProgress.containsKey(key);
            if (existing == null && !pending) {
                startCapture();
                return;
            }
            var activity = window == null ? null : window.getActivity().get();
            var dialogManager = window == null ? null : window.getModalDialogManager();
            if (activity == null
                    || dialogManager == null
                    || activity.isFinishing()
                    || activity.isDestroyed()) {
                showResult(application, false);
                return;
            }
            new DuplicateDownloadDialog()
                    .showForPage(
                            activity,
                            dialogManager,
                            UrlFormatter.formatUrlForDisplayOmitUsernamePassword(url),
                            existing == null && pending,
                            () -> {
                                if (!isCurrent()) return;
                                if (existing != null) {
                                    OfflineContentAggregatorFactory.openPublishedArchive(existing);
                                } else {
                                    DownloadUtils.showDownloadManager(
                                            activity,
                                            tab,
                                            null,
                                            DownloadOpenSource.DUPLICATE_DOWNLOAD_DIALOG);
                                }
                            },
                            confirmed -> {
                                if (confirmed && isCurrent()) startCapture();
                            });
        }

        void startCapture() {
            var key = key();
            if (displayedPage && tab != null && session != null) {
                captureStarted(key);
                PageArchiveStore.save(
                        application,
                        session,
                        key.profileName(),
                        tab.getTitle(),
                        url,
                        () -> !DownloadUtils.isDownloadRestrictedByPolicy(profile),
                        archive -> captureCompleted(key, archive));
                return;
            }

            sCapturesInProgress.merge(key, 1, Integer::sum);
            OfflinePageRequestQueue.getInstance().enqueue(
                    profile,
                    url,
                    accepted -> {
                        captureFinished(key);
                        if (accepted) {
                            ArchiveDownloadNotifications.requestPermission();
                            DownloadUtils.showDownloadStartToast(application);
                        } else {
                            showResult(application, false);
                        }
                    });
        }

        private void captureStarted(ArchiveKey key) {
            sCapturesInProgress.merge(key, 1, Integer::sum);
            ArchiveDownloadNotifications.requestPermission();
            DownloadUtils.showDownloadStartToast(application);
        }

        private void captureCompleted(ArchiveKey key, @Nullable Uri archive) {
            captureFinished(key);
            if (archive == null) {
                showResult(application, false);
                return;
            }
            sArchiveVersion++;
            ArchiveDownloadNotifications.post(application, archive, null, () -> true, () -> {});
            showResult(application, true);
        }

        private void captureFinished(ArchiveKey key) {
            sCapturesInProgress.computeIfPresent(
                    key, (unused, count) -> count == 1 ? null : count - 1);
        }
    }

    static void showResult(Context context, boolean saved) {
        Toast.makeText(
                        context,
                        saved
                                ? R.string.download_notification_completed
                                : R.string.download_notification_failed,
                        Toast.LENGTH_SHORT)
                .show();
    }

    static boolean canDownload(Tab tab) {
        return !tab.isIncognito()
                && !tab.isNativePage()
                && !tab.isShowingErrorPage()
                && tab.getPageSession().canSaveOfflinePage();
    }
}

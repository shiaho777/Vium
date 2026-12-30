package org.chromium.chrome.browser.download;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;

import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.download.dialogs.DangerousDownloadDialog;
import org.chromium.chrome.browser.download.dialogs.DownloadLocationDialogController;
import org.chromium.chrome.browser.download.dialogs.DownloadLocationDialogCoordinator;
import org.chromium.chrome.browser.download.dialogs.InsecureDownloadDialog;
import org.chromium.chrome.browser.download.items.OfflineContentAggregatorFactory;
import org.chromium.chrome.browser.download.items.OfflineContentAggregatorFactory.DownloadDestination;
import org.chromium.chrome.browser.download.items.PdfDownloadStore;
import org.chromium.chrome.browser.download.service.DownloadTaskScheduler;
import org.chromium.chrome.browser.download.settings.DownloadLocationHelperImpl;
import org.chromium.chrome.browser.engine.PageDownloadRequest;
import org.chromium.chrome.browser.engine.PageSession;
import org.chromium.chrome.browser.policy.PolicyServiceFactory;
import org.chromium.chrome.browser.profiles.OtrProfileId;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.components.offline_items_collection.LaunchLocation;
import org.chromium.components.offline_items_collection.OpenParams;
import org.chromium.components.download.DownloadTaskType;
import org.chromium.ui.base.WindowAndroid;
import org.chromium.ui.widget.Toast;
import org.chromium.url.GURL;

import java.io.File;

@NullMarked
@ServiceImpl(PageDownloadHandler.class)
public final class DownloadController implements PageDownloadHandler {
    @Override
    public void handlePageDownload(Tab tab, PageDownloadRequest request) {
        if (request.response() == null && !request.canReplay()) {
            if (!tab.isDestroyed() && tab.isUserInteractable()) showFailure(tab.getContext());
            return;
        }
        startDownload(tab, request);
    }

    public static void downloadUrl(String url, Tab tab) {
        var cookies = tab.getPageSession().getCookiesForExplicitDownload(url);
        if (cookies == null) {
            if (!tab.isDestroyed() && tab.isUserInteractable()) showFailure(tab.getContext());
            return;
        }
        startDownload(tab, new PageDownloadRequest(url, null, null, null, -1, true,
                !cookies.header().isEmpty(), true, cookies));
    }

    private static void startDownload(Tab tab, PageDownloadRequest download) {
        if (tab.isDestroyed() || tab.isClosing() || !tab.isUserInteractable()) {
            return;
        }
        var context = tab.getContext().getApplicationContext();
        var target = new GURL(download.url());
        if (!target.isValid()) {
            showFailure(context);
            return;
        }
        var uri = Uri.parse(target.getSpec());
        var session = tab.getPageSession();
        var userAgent = session.getUserAgentForExplicitDownload();
        var window = tab.getWindowAndroid();
        if (!uri.isHierarchical()
                || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                || uri.getEncodedUserInfo() != null
                || userAgent == null
                || window == null
                || !allowsUnclassifiedDownload()) {
            showFailure(context);
            return;
        }
        String downloadUrl = uri.buildUpon().fragment(null).build().toString();
        GURL pageUrl = tab.getUrl();
        long navigationStart = tab.getNavigationStartMs();
        @Nullable String otrProfileId = OtrProfileId.serialize(tab.getProfile().getOtrProfileId());
        PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
            String fileName = publicFileName(download);
            PostTask.postTask(TaskTraits.UI_DEFAULT, () -> new NetworkDownload(
                    tab, context, window, session, pageUrl, navigationStart, downloadUrl, fileName,
                    userAgent, download.userAgent() == null ? userAgent : download.userAgent(),
                    download.mimeType(), download.contentLength(), download.userGesture(),
                    download.cookies(), otrProfileId, download.response()).chooseLocation());
        });
    }

    private record NetworkDownload(
            Tab tab,
            Context context,
            WindowAndroid window,
            PageSession session,
            GURL pageUrl,
            long navigationStartMs,
            String url,
            String fileName,
            String currentUserAgent,
            String userAgent,
            @Nullable String mimeType,
            long totalBytes,
            boolean userGesture,
            PageDownloadRequest.@Nullable RequestCookies cookies,
            @Nullable String otrProfileId, java.io.@Nullable InputStream response) implements DownloadLocationDialogController {
        boolean isCurrent() {
            return !tab.isDestroyed()
                    && !tab.isClosing()
                    && tab.isUserInteractable()
                    && tab.getWindowAndroid() == window
                    && tab.getPageSession() == session
                    && tab.getNavigationStartMs() == navigationStartMs
                    && pageUrl.equals(tab.getUrl())
                    && currentUserAgent.equals(session.getUserAgentForExplicitDownload())
                    && allowsUnclassifiedDownload();
        }

        private File defaultDirectory() {
            String directory = DownloadDialogBridge.getDownloadDefaultDirectory(tab.getProfile());
            return directory.isEmpty()
                    ? Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    : new File(directory);
        }

        void chooseLocation() {
            var activity = window.getActivity().get();
            var manager = window.getModalDialogManager();
            if (!isCurrent() || activity == null || manager == null) return;
            var profile = tab.getProfile();
            var suggestedPath = new File(defaultDirectory(), fileName);
            if (!DownloadDialogBridge.getPromptForDownload(profile)
                    && DownloadDialogBridge.getPromptForDownloadAndroid(profile)
                            == DownloadPromptStatus.DONT_SHOW) {
                confirmFile(suggestedPath);
                return;
            }
            var dialog = new DownloadLocationDialogCoordinator();
            dialog.initialize(this);
            dialog.showDialog(
                    activity,
                    manager,
                    totalBytes,
                    DownloadLocationDialogType.DEFAULT,
                    suggestedPath.getAbsolutePath(),
                    new DownloadLocationHelperImpl(profile));
        }

        @Override
        public void onDownloadLocationDialogComplete(String returnedPath, boolean didUserConfirm) {
            if (!isCurrent()) return;
            File destination = new File(returnedPath);
            if (!didUserConfirm) destination = new File(defaultDirectory(), destination.getName());
            confirmFile(destination);
        }

        @Override
        public void onDownloadLocationDialogCanceled() {
            if (response != null) {
                try { response.close(); } catch (java.io.IOException ignored) {}
            }
        }

        private void confirmFile(File destination) {
            var activity = window.getActivity().get();
            var manager = window.getModalDialogManager();
            if (!isCurrent() || activity == null || manager == null) return;
            if ("https".equals(Uri.parse(pageUrl.getSpec()).getScheme())
                    && "http".equals(Uri.parse(url).getScheme())) {
                new InsecureDownloadDialog()
                        .show(
                                activity,
                                manager,
                                destination.getName(),
                                totalBytes,
                                accepted -> {
                                    if (accepted) confirmFileType(destination);
                                });
            } else {
                confirmFileType(destination);
            }
        }

        private void confirmFileType(File destination) {
            var activity = window.getActivity().get();
            var manager = window.getModalDialogManager();
            if (!isCurrent() || activity == null || manager == null) return;
            if (WebViewDownloadFileTypes.requiresWarning(destination.getName(), userGesture)
                    || WebViewDownloadFileTypes.requiresWarning(fileName, userGesture)) {
                var domain = Uri.parse(url).getHost();
                new DangerousDownloadDialog().show(
                        activity,
                        manager,
                        destination.getName(),
                        totalBytes,
                        domain == null ? "" : domain,
                        R.drawable.ic_warning_red_24dp,
                        event -> {
                            if (event
                                    == DangerousDownloadDialog.DangerousDownloadDialogEvent
                                            .DANGEROUS_DOWNLOAD_DIALOG_CONFIRM) {
                                reserve(destination, false);
                            }
                        },
                        true);
            } else {
                reserve(destination, false);
            }
        }

        void reserve(File destination, boolean keepBoth) {
            if (!isCurrent()) return;
            var directory = destination.getParentFile();
            if (directory == null) {
                showFailure(context);
                return;
            }
            OfflineContentAggregatorFactory.reserveDownloadDestination(
                    directory, destination.getName(), keepBoth, this::onDestinationResolved);
        }

        private void onDestinationResolved(@Nullable DownloadDestination destination) {
            if (!isCurrent()) {
                if (destination != null && destination.reserved()) {
                    OfflineContentAggregatorFactory.finishDownloadReservation(destination, null);
                }
                return;
            }
            if (destination == null) {
                showFailure(context);
            } else if (destination.reserved()) {
                enqueue(destination);
            } else {
                showDuplicateDialog(destination);
            }
        }

        private void showDuplicateDialog(DownloadDestination destination) {
            var activity = window.getActivity().get();
            var modalDialogManager = window.getModalDialogManager();
            if (activity == null || modalDialogManager == null) {
                showFailure(context);
                return;
            }
            var existing = destination.existingItem();
            new DuplicateDownloadDialog()
                    .showForFile(
                            activity,
                            modalDialogManager,
                            destination.fileName(),
                            existing == null ? 0 : existing.totalSizeBytes,
                            () -> {
                                if (!isCurrent()) return;
                                if (existing != null && existing.isOpenable && existing.id != null) {
                                    OfflineContentAggregatorFactory.get()
                                            .openItem(new OpenParams(LaunchLocation.DOWNLOAD_HOME), existing.id);
                                } else {
                                    DownloadUtils.showDownloadManager(
                                            activity, tab, null, DownloadOpenSource.DUPLICATE_DOWNLOAD_DIALOG);
                                }
                            },
                            confirmed -> {
                                if (confirmed) {
                                    reserve(
                                            new File(destination.directory(), destination.fileName()),
                                            true);
                                }
                            });
        }

        private void enqueue(DownloadDestination destination) {
            if (OfflineContentAggregatorFactory.enqueueNetworkDownload(destination, url, userAgent,
                    mimeType, totalBytes, cookies == null ? null : cookies.header(), otrProfileId, response)) {
                DownloadUtils.showDownloadStartToast(context);
                if (response == null && otrProfileId == null && (cookies == null || cookies.header().isEmpty())) {
                    DownloadTaskScheduler.scheduleTask(DownloadTaskType.DOWNLOAD_AUTO_RESUMPTION_TASK,
                            false, false, 0, 0, 3600);
                }
            } else {
                OfflineContentAggregatorFactory.finishDownloadReservation(destination, null);
                showFailure(context);
            }
        }
    }

    public static void downloadLocalFile(String uri, @Nullable String suggestedFileName, Tab tab) {
        if (tab.isDestroyed() || tab.isClosing()) return;
        var context = tab.getContext().getApplicationContext();
        if (!allowsUnclassifiedDownload()) {
            showFailure(context);
            return;
        }
        PdfDownloadStore.save(
                context,
                Uri.parse(uri),
                suggestedFileName,
                saved -> {
                    if (saved) {
                        Toast.makeText(
                                        context,
                                        R.string.download_notification_completed,
                                        Toast.LENGTH_SHORT)
                                .show();
                    } else {
                        showFailure(context);
                    }
                });
    }

    private static String publicFileName(PageDownloadRequest download) {
        String name =
                WebViewDownloadFileTypes.generateFileName(
                                download.url(), download.contentDisposition(), download.mimeType())
                        .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_")
                        .trim();
        if (name.isEmpty() || name.startsWith(".")) return "download";
        return name;
    }

    private static boolean allowsUnclassifiedDownload() {
        Integer restriction =
                PolicyServiceFactory.getGlobalPolicyService()
                        .getPolicies()
                        .getIntValue("DownloadRestrictions");
        return restriction == null || restriction == 0;
    }

    private static void showFailure(Context context) {
        Toast.makeText(context, R.string.download_notification_failed, Toast.LENGTH_SHORT).show();
    }
}

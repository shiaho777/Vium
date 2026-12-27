package org.chromium.chrome.browser.download;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.format.DateUtils;

import org.json.JSONException;
import org.json.JSONObject;

import org.chromium.base.ApplicationStatus;
import org.chromium.base.Callback;
import org.chromium.base.ContextUtils;
import org.chromium.base.Log;
import org.chromium.base.ThreadUtils;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.SequencedTaskRunner;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.download.items.PageArchiveStore;
import org.chromium.chrome.browser.init.ChromeBrowserInitializer;
import org.chromium.chrome.browser.offlinepages.BackgroundScheduler;
import org.chromium.chrome.browser.offlinepages.TriggerConditions;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileResolver;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

@NullMarked
public final class OfflinePageRequestQueue {
    private static final String TAG = "OfflinePageQueue";
    private static final String PREFERENCES = "vium_offline_page_requests_v1";
    private static final int NO_AUTO_FETCH_TAB = -1;
    private static final int MAX_AUTO_FETCH_REQUESTS = 3;
    private static final int MAX_FAILURES = 3;
    private static final TriggerConditions CONDITIONS = new TriggerConditions(false, 0, false);

    private static final class Holder {
        static final OfflinePageRequestQueue INSTANCE =
                new OfflinePageRequestQueue(ContextUtils.getApplicationContext());
    }

    private final Context mContext;
    private final SharedPreferences mRequests;
    private final SequencedTaskRunner mDisk =
            PostTask.createSequencedTaskRunner(TaskTraits.USER_VISIBLE_MAY_BLOCK);
    private final Set<String> mDeferredFetches = new HashSet<>();
    private @Nullable Run mRun;

    private OfflinePageRequestQueue(Context context) {
        mContext = context;
        mRequests = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    public static OfflinePageRequestQueue getInstance() {
        return Holder.INSTANCE;
    }

    void enqueue(Profile profile, String url, Callback<Boolean> callback) {
        ThreadUtils.checkUiThread();
        var request =
                new Request(
                        UUID.randomUUID().toString(),
                        new ProfileResolver().tokenize(profile),
                        url,
                        System.currentTimeMillis(),
                        0,
                        NO_AUTO_FETCH_TAB,
                        false);
        mDisk.execute(
                () -> {
                    boolean stored = write(request);
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> {
                                if (stored) schedule();
                                callback.onResult(stored);
                            });
                });
    }

    enum AutoFetchResult {
        SCHEDULED,
        ALREADY_SCHEDULED,
        QUOTA,
        FAILED
    }

    void enqueueAutoFetch(
            Profile profile, int tabId, String url, boolean userRequested,
            Callback<AutoFetchResult> callback) {
        ThreadUtils.checkUiThread();
        String token = new ProfileResolver().tokenize(profile);
        String source = PageArchiveStore.withoutFragment(url);
        mDisk.execute(
                () -> {
                    var result = storeAutoFetch(token, tabId, source, userRequested);
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> {
                                if (result == AutoFetchResult.SCHEDULED) {
                                    updateAutoFetchNotification(token);
                                    schedule();
                                }
                                callback.onResult(result);
                            });
                });
    }

    private AutoFetchResult storeAutoFetch(
            String token, int tabId, String source, boolean userRequested) {
        int count = 0;
        for (var request : autoFetchRequests(token)) {
            if (source.equals(request.url())) return AutoFetchResult.ALREADY_SCHEDULED;
            count++;
        }
        if (!userRequested && count >= MAX_AUTO_FETCH_REQUESTS) return AutoFetchResult.QUOTA;
        var request = new Request(
                UUID.randomUUID().toString(), token, source, System.currentTimeMillis(),
                0, tabId, false);
        if (!write(request)) return AutoFetchResult.FAILED;
        mDeferredFetches.add(request.id());
        return AutoFetchResult.SCHEDULED;
    }

    void onTabChanged(Profile profile, int tabId, @Nullable String url) {
        ThreadUtils.checkUiThread();
        String token = new ProfileResolver().tokenize(profile);
        String source = url == null ? null : PageArchiveStore.withoutFragment(url);
        changeAutoFetchRequests(
                token,
                request -> false,
                request -> request.autoFetchTabId() == tabId && !request.url().equals(source),
                () -> {});
    }

    void cancelAutoFetch(Profile profile, String url) {
        ThreadUtils.checkUiThread();
        String token = new ProfileResolver().tokenize(profile);
        String source = PageArchiveStore.withoutFragment(url);
        changeAutoFetchRequests(
                token, request -> request.url().equals(source), request -> false, () -> {});
    }

    void cancelAutoFetch(String token, Runnable onComplete) {
        ThreadUtils.checkUiThread();
        changeAutoFetchRequests(token, request -> true, request -> false, onComplete);
    }

    private void changeAutoFetchRequests(
            String token, Predicate<Request> remove, Predicate<Request> expose, Runnable onComplete) {
        mDisk.execute(
                () -> {
                    Set<String> removed = new HashSet<>();
                    var edit = mRequests.edit();
                    boolean changed = false;
                    boolean exposed = false;
                    for (var request : autoFetchRequests(token)) {
                        if (remove.test(request)) {
                            edit.remove(request.id());
                            removed.add(request.id());
                            mDeferredFetches.remove(request.id());
                            changed = true;
                        } else if (!request.showProgress() && expose.test(request)) {
                            changed |= putRequest(edit, request.withProgress());
                            exposed |= mDeferredFetches.remove(request.id());
                        }
                    }
                    if (changed && !edit.commit()) {
                        Log.w(TAG, "Could not persist changed offline fetch requests");
                    }
                    boolean refresh = changed;
                    boolean startEligibleFetches = exposed;
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> {
                                if (refresh) updateAutoFetchNotification(token);
                                stopRemovedCapture(removed);
                                if (startEligibleFetches) schedule();
                                for (String id : removed) {
                                    PageArchiveStore.forgetQueuedPublication(mContext, id);
                                }
                                onComplete.run();
                            });
                });
    }

    private void stopRemovedCapture(Set<String> removed) {
        var run = mRun;
        if (run == null || run.request == null || !removed.contains(run.request.id())) return;
        run.request = null;
        var cancel = run.cancelCapture;
        run.cancelCapture = null;
        if (cancel != null) cancel.run();
        loadNext(run);
    }

    private Iterable<Request> autoFetchRequests(String token) {
        var requests = new ArrayList<Request>();
        for (var entry : mRequests.getAll().entrySet()) {
            var request = decode(entry.getKey(), entry.getValue());
            if (request != null && request.isAutoFetch() && token.equals(request.profileToken())) {
                requests.add(request);
            }
        }
        return requests;
    }

    private void updateAutoFetchNotification(String token) {
        int count = 0;
        boolean show = false;
        for (var request : autoFetchRequests(token)) {
            count++;
            show |= request.showProgress();
        }
        WebViewAutoFetchNotifier.updateProgress(mContext, token, show ? count : 0);
    }

    void reschedulePendingRequests() {
        PageArchiveStore.prunePrivateArchives(mContext);
        mDisk.execute(
                () -> {
                    if (nextRequest() != null) {
                        var visibleProfiles = new HashSet<String>();
                        for (var entry : mRequests.getAll().entrySet()) {
                            var request = decode(entry.getKey(), entry.getValue());
                            if (request != null && request.isAutoFetch() && request.showProgress()) {
                                visibleProfiles.add(request.profileToken());
                            }
                        }
                        PostTask.postTask(
                                TaskTraits.UI_DEFAULT,
                                () -> {
                                    for (String token : visibleProfiles) {
                                        updateAutoFetchNotification(token);
                                    }
                                    schedule();
                                });
                    }
                });
    }

    boolean hasPendingRequest(String profileToken, String url) {
        for (var entry : mRequests.getAll().entrySet()) {
            Request request = decode(entry.getKey(), entry.getValue());
            if (request != null
                    && profileToken.equals(request.profileToken())
                    && url.equals(PageArchiveStore.withoutFragment(request.url()))) {
                return true;
            }
        }
        return false;
    }

    private void schedule() {
        if (mRun == null) BackgroundScheduler.getInstance().scheduleBackup(CONDITIONS, 0);
    }

    public boolean start(Callback<Boolean> callback) {
        ThreadUtils.checkUiThread();
        if (mRun != null) return false;
        var run = new Run(callback);
        mRun = run;
        loadNext(run);
        return true;
    }

    public boolean stop() {
        ThreadUtils.checkUiThread();
        var run = mRun;
        mRun = null;
        if (run != null && run.cancelCapture != null) run.cancelCapture.run();
        return true;
    }

    private void loadNext(Run run) {
        mDisk.execute(
                () -> {
                    var next = nextRequest();
                    PostTask.postTask(TaskTraits.UI_DEFAULT, () -> runNext(run, next));
                });
    }

    private void runNext(Run run, @Nullable Request request) {
        if (mRun != run) return;
        if (request == null) {
            finish(run, false);
            return;
        }
        if (!mRequests.contains(request.id())) {
            loadNext(run);
            return;
        }
        run.request = request;
        if (System.currentTimeMillis() - request.createdAt() >= DateUtils.WEEK_IN_MILLIS) {
            completeRequest(run, request, false, true);
            return;
        }
        var factories = ChromeBrowserInitializer.getInstance().getPageSessionFactories();
        if (factories == null) {
            finish(run, true);
            return;
        }
        new ProfileResolver().resolveProfile(
                request.profileToken(),
                profile -> {
                    if (!isCurrent(run, request)) return;
                    if (profile == null
                            || !profile.isLocalProfile()
                            || profile.isOffTheRecord()
                            || DownloadUtils.isDownloadRestrictedByPolicy(profile)
                            || !OfflinePageDownloadBackend.canSaveUrl(request.url())) {
                        completeRequest(run, request, false, true);
                        return;
                    }
                    run.cancelCapture = PageArchiveStore.saveQueuedLink(
                            mContext,
                            factories.apply(profile),
                            profile.getBaseName(),
                            request.url(),
                            request.id(),
                            request.isAutoFetch(),
                            () -> !DownloadUtils.isDownloadRestrictedByPolicy(profile),
                            () -> mRequests.contains(request.id()),
                            saved -> onCaptureComplete(run, request, saved));
                });
    }

    private void onCaptureComplete(Run run, Request request, boolean saved) {
        if (!isCurrent(run, request)) return;
        run.cancelCapture = null;
        if (!saved) {
            completeRequest(run, request, false, false);
            return;
        }
        mDisk.execute(
                () -> {
                    var archive = PageArchiveStore.readPublishedRequest(mContext, request.id());
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> {
                                if (!isCurrent(run, request)) return;
                                if (archive == null) {
                                    completeRequest(run, request, true, false);
                                    return;
                                }
                                ArchiveDownloadNotifications.post(
                                        mContext,
                                        archive.uri(),
                                        request.isAutoFetch()
                                                ? new ArchiveDownloadNotifications.AutoFetchOrigin(
                                                        request.autoFetchTabId(),
                                                        request.url(),
                                                        archive.pageTitle())
                                                : null,
                                        () -> isCurrent(run, request),
                                        () -> completeRequest(run, request, true, false));
                            });
                });
    }

    private void completeRequest(Run run, Request request, boolean saved, boolean terminalFailure) {
        if (!isCurrent(run, request)) return;
        run.cancelCapture = null;
        boolean done = saved || terminalFailure || request.failures() + 1 >= MAX_FAILURES;
        mDisk.execute(
                () -> {
                    var current = decode(request.id(), mRequests.getString(request.id(), null));
                    if (current == null) return;
                    boolean committed =
                            done ? mRequests.edit().remove(request.id()).commit()
                                    : write(current.afterFailure());
                    if (done && committed) {
                        mDeferredFetches.remove(request.id());
                        PageArchiveStore.forgetQueuedPublication(mContext, request.id());
                    }
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> {
                                if (mRun != run || run.request != request) return;
                                if (!committed || !done) {
                                    finish(run, true);
                                    return;
                                }
                                if (request.isAutoFetch()) {
                                    updateAutoFetchNotification(request.profileToken());
                                } else if (ApplicationStatus.isInitialized()
                                        && ApplicationStatus.hasVisibleActivities()) {
                                    OfflinePageDownloadBackend.showResult(mContext, saved);
                                }
                                run.request = null;
                                loadNext(run);
                            });
                });
    }

    private boolean isCurrent(Run run, Request request) {
        return mRun == run && run.request == request && mRequests.contains(request.id());
    }

    private void finish(Run run, boolean retry) {
        mRun = null;
        run.callback.onResult(retry);
    }

    private @Nullable Request nextRequest() {
        Request next = null;
        for (var entry : mRequests.getAll().entrySet()) {
            var candidate = decode(entry.getKey(), entry.getValue());
            if (candidate != null
                    && (!mDeferredFetches.contains(candidate.id())
                            || System.currentTimeMillis() - candidate.createdAt() >= DateUtils.WEEK_IN_MILLIS)
                    && (next == null || candidate.createdAt() < next.createdAt())) {
                next = candidate;
            }
        }
        return next;
    }

    private boolean write(Request request) {
        var edit = mRequests.edit();
        return putRequest(edit, request) && edit.commit();
    }

    private static boolean putRequest(SharedPreferences.Editor edit, Request request) {
        try {
            var data = new JSONObject();
            data.put("profile", request.profileToken());
            data.put("url", request.url());
            data.put("created", request.createdAt());
            data.put("failures", request.failures());
            if (request.isAutoFetch()) {
                data.put("autoFetchTab", request.autoFetchTabId());
                data.put("showProgress", request.showProgress());
            }
            edit.putString(request.id(), data.toString());
            return true;
        } catch (JSONException failure) {
            Log.w(TAG, "Could not store an offline page request", failure);
            return false;
        }
    }

    private static @Nullable Request decode(String id, @Nullable Object value) {
        if (!(value instanceof String json)) return null;
        try {
            var data = new JSONObject(json);
            return new Request(
                    id,
                    data.getString("profile"),
                    data.getString("url"),
                    data.getLong("created"),
                    data.getInt("failures"),
                    data.optInt("autoFetchTab", NO_AUTO_FETCH_TAB),
                    data.optBoolean("showProgress"));
        } catch (JSONException failure) {
            Log.w(TAG, "Could not read an offline page request", failure);
            return null;
        }
    }

    private record Request(
            String id, String profileToken, String url, long createdAt, int failures,
            int autoFetchTabId, boolean showProgress) {
        boolean isAutoFetch() {
            return autoFetchTabId != NO_AUTO_FETCH_TAB;
        }

        Request afterFailure() {
            return new Request(
                    id, profileToken, url, createdAt, failures + 1, autoFetchTabId, showProgress);
        }

        Request withProgress() {
            return new Request(id, profileToken, url, createdAt, failures, autoFetchTabId, true);
        }
    }

    private static final class Run {
        final Callback<Boolean> callback;
        @Nullable Request request;
        @Nullable Runnable cancelCapture;

        Run(Callback<Boolean> callback) {
            this.callback = callback;
        }
    }
}

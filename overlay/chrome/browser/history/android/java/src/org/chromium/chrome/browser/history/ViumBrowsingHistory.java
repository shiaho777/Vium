package org.chromium.chrome.browser.history;

import org.jni_zero.CalledByNative;
import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.Callback;
import org.chromium.base.StrictModeContext;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.url.GURL;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@JNINamespace("vium")
@NullMarked
final class ViumBrowsingHistory implements LocalProfileHistory.Session {
    private final LocalProfileHistory.Observer mObserver;
    private long mNativeSession;
    private boolean mDestroyed;
    private final boolean mArchive;

    ViumBrowsingHistory(File directory, LocalProfileHistory.Observer observer) {
        this(directory, observer, false);
    }

    ViumBrowsingHistory(File directory, LocalProfileHistory.Observer observer, boolean archive) {
        mArchive = archive;
        mObserver = observer;
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            mNativeSession = ViumBrowsingHistoryJni.get().create(this, directory.getAbsolutePath());
            if (archive && mNativeSession == 0) throw new IllegalStateException();
        }
    }

    @Override
    public void destroy() {
        mDestroyed = true;
        if (mNativeSession != 0) {
            ViumBrowsingHistoryJni.get().destroy(mNativeSession);
            mNativeSession = 0;
        }
    }

    @Override
    public void queryHistory(String query, QueryOptions options) {
        if (mDestroyed) return;
        if (mNativeSession == 0) {
            onQueryComplete(List.of(), false);
            onOtherFormsOfHistory(false);
            return;
        }
        ViumBrowsingHistoryJni.get()
                .queryHistory(
                        mNativeSession,
                        new ArrayList<>(),
                        query,
                        options.appId,
                        options.hostName,
                        options.clientIds,
                        options.includeUserVisits,
                        options.includeActorVisits,
                        options.beginTimeMs,
                        options.endTimeMs, mArchive);
    }

    @Override
    public void queryHistoryContinuation() {
        if (mNativeSession != 0) {
            ViumBrowsingHistoryJni.get().queryHistoryContinuation(mNativeSession, new ArrayList<>());
        }
    }

    @Override
    public void queryApps() {
        if (mDestroyed) return;
        if (mNativeSession != 0) {
            ViumBrowsingHistoryJni.get().queryApps(mNativeSession);
        } else {
            mObserver.onQueryAppsComplete(List.of());
        }
    }

    @Override
    public List<LocalProfileHistory.TimePeriod> getTimePeriods() {
        List<LocalProfileHistory.TimePeriod> periods = new ArrayList<>();
        if (!mDestroyed) ViumBrowsingHistoryJni.get().collectTimePeriods(periods);
        return periods;
    }

    @Override
    public void getLastVisitToHostBeforeRecentNavigations(String host, Callback<Long> callback) {
        if (mDestroyed) return;
        if (mNativeSession != 0) {
            ViumBrowsingHistoryJni.get()
                    .getLastVisit(
                            mNativeSession,
                            host,
                            timestamp -> {
                                if (!mDestroyed) callback.onResult(timestamp);
                            });
        } else {
            callback.onResult(0L);
        }
    }

    @Override
    public void markItemForRemoval(GURL url, @Nullable String appId, Map<GURL, long[]> timestamps) {
        if (mNativeSession != 0) {
            ViumBrowsingHistoryJni.get()
                    .markItemForRemoval(mNativeSession, url, appId, timestamps);
        }
    }

    @Override
    public void removeItems(boolean allowed) {
        if (mDestroyed) return;
        if (mNativeSession != 0) {
            ViumBrowsingHistoryJni.get().removeItems(mNativeSession, allowed, mArchive);
        } else {
            mObserver.onRemoveComplete(false);
        }
    }

    @CalledByNative
    private static void addEntry(
            List<LocalProfileHistory.Entry> entries,
            @JniType("GURL") GURL url,
            @JniType("std::u16string") String domain,
            @JniType("std::u16string") String title,
            @JniType("std::optional<std::string>") @Nullable String appId,
            long mostRecentTimeMs,
            @JniType("std::vector<GURL>") List<GURL> urls,
            @JniType("std::vector<std::vector<int64_t>>") List<long[]> timestamps,
            boolean blocked,
            boolean actorVisit) {
        Map<GURL, long[]> visits = new HashMap<>();
        for (int i = 0; i < urls.size(); i++) {
            visits.put(urls.get(i), timestamps.get(i));
        }
        entries.add(
                new LocalProfileHistory.Entry(
                        url, domain, title, appId, mostRecentTimeMs, visits, blocked, actorVisit));
    }

    @CalledByNative
    private static void addTimePeriod(
            List<LocalProfileHistory.TimePeriod> periods,
            int id,
            @JniType("std::u16string") String label,
            long beginTimeMs,
            long endTimeMs) {
        periods.add(new LocalProfileHistory.TimePeriod(id, label, beginTimeMs, endTimeMs));
    }

    @CalledByNative
    private void onQueryComplete(List<LocalProfileHistory.Entry> entries, boolean hasMore) {
        if (!mDestroyed) mObserver.onQueryComplete(entries, hasMore);
    }

    @CalledByNative
    private void onQueryAppsComplete(@JniType("std::vector<std::string>") List<String> appIds) {
        if (!mDestroyed) mObserver.onQueryAppsComplete(appIds);
    }

    @CalledByNative
    private void onRemoveComplete(boolean succeeded) {
        if (!mDestroyed) mObserver.onRemoveComplete(succeeded);
    }

    @CalledByNative
    private void onHistoryDeleted() {
        if (!mDestroyed) mObserver.onHistoryDeleted();
    }

    @CalledByNative
    private void onOtherFormsOfHistory(boolean available) {
        if (!mDestroyed) mObserver.onOtherFormsOfHistory(available);
    }

    @NativeMethods
    interface Natives {
        long create(ViumBrowsingHistory session, @JniType("std::string") String directory);

        void destroy(long sessionHandle);

        void queryHistory(
                long sessionHandle,
                List<LocalProfileHistory.Entry> entries,
                @JniType("std::u16string") String query,
                @JniType("std::optional<std::string>") @Nullable String appId,
                @JniType("std::optional<std::string>") @Nullable String hostname,
                @JniType("std::vector<std::string>") List<String> clientIds,
                boolean includeUserVisits,
                boolean includeActorVisits,
                long beginTimeMs,
                long endTimeMs, boolean archive);

        void queryHistoryContinuation(long sessionHandle, List<LocalProfileHistory.Entry> entries);

        void queryApps(long sessionHandle);

        void collectTimePeriods(List<LocalProfileHistory.TimePeriod> periods);

        void getLastVisit(
                long sessionHandle, @JniType("std::string") String host, Callback<Long> callback);

        void markItemForRemoval(
                long sessionHandle,
                @JniType("GURL") GURL url,
                @JniType("std::optional<std::string>") @Nullable String appId,
                @JniType("std::map<GURL, std::vector<int64_t>>") Map<GURL, long[]> timestamps);

        void removeItems(long sessionHandle, boolean allowed, boolean archive);
    }
}

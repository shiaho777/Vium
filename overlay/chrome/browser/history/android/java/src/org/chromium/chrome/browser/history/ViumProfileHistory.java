package org.chromium.chrome.browser.history;

import android.graphics.Bitmap;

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

@JNINamespace("vium")
@NullMarked
public final class ViumProfileHistory implements LocalProfileHistory.Provider {
    private static final ViumProfileHistory PROVIDER = new ViumProfileHistory();

    private ViumProfileHistory() {}

    public static boolean importVisit(File directory, GURL url, String title, long visitTimeUs) {
        return ViumProfileHistoryJni.get().recordVisit(
                directory.getAbsolutePath(), url, title, null, false, visitTimeUs);
    }

    public static LocalProfileHistory.Session archiveSession(
            File directory, LocalProfileHistory.Observer observer) {
        return new ViumBrowsingHistory(directory, observer, true);
    }

    public static void install() {
        LocalProfileHistory.install(PROVIDER);
    }

    @Override
    public boolean recordVisit(
            File directory,
            GURL url,
            @Nullable String title,
            @Nullable String appId,
            boolean forwardOrBack) {
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            return ViumProfileHistoryJni.get()
                    .recordVisit(directory.getAbsolutePath(), url, title, appId, forwardOrBack, 0);
        }
    }

    @Override
    public void setPageTitle(File directory, GURL url, String title) {
        ViumProfileHistoryJni.get().setPageTitle(directory.getAbsolutePath(), url, title);
    }

    @Override
    public void setPageFavicon(File directory, GURL url, Bitmap favicon) {
        ViumProfileHistoryJni.get().setPageFavicon(directory.getAbsolutePath(), url, favicon);
    }

    @Override
    public void getPageTitleForUrl(File directory, GURL url, Callback<String> callback) {
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            ViumProfileHistoryJni.get()
                    .getPageTitleForUrl(directory.getAbsolutePath(), url, callback);
        }
    }

    @Override
    public LocalProfileHistory.Session openSession(
            File directory, LocalProfileHistory.Observer observer) {
        return new ViumBrowsingHistory(directory, observer);
    }

    @Override
    public Runnable observeDeletions(
            File directory, LocalProfileHistory.DeletionObserver observer) {
        long handle;
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            handle =
                    ViumProfileHistoryJni.get()
                            .observeDeletions(directory.getAbsolutePath(), observer);
        }
        return () -> ViumProfileHistoryJni.get().stopObservingDeletions(handle);
    }

    @Override
    public void clearHistory(File directory, int timePeriod, Runnable onComplete) {
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            ViumProfileHistoryJni.get()
                    .clearHistory(directory.getAbsolutePath(), timePeriod, onComplete);
        }
    }

    @Override
    public void getHistorySummary(File directory, int timePeriod, Callback<String> callback) {
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            ViumProfileHistoryJni.get()
                    .getHistorySummary(directory.getAbsolutePath(), timePeriod, callback);
        }
    }

    @Override
    public void getDomainVisits(
            File directory, int timePeriod, Callback<LocalProfileHistory.DomainVisits> callback) {
        try (StrictModeContext ignored = StrictModeContext.allowDiskWrites()) {
            ViumProfileHistoryJni.get()
                    .getDomainVisits(directory.getAbsolutePath(), timePeriod, callback);
        }
    }

    @CalledByNative
    private static LocalProfileHistory.DomainVisits createDomainVisits(
            @JniType("std::u16string") String lastVisitedDomain, int domainCount) {
        return new LocalProfileHistory.DomainVisits(lastVisitedDomain, domainCount);
    }

    @CalledByNative
    private static void notifyHistoryDeleted(
            LocalProfileHistory.DeletionObserver observer,
            @JniType("std::vector<std::string>") String[] urls,
            boolean validTimeRange,
            boolean allTime) {
        observer.onURLsDeleted(urls, validTimeRange, allTime);
    }

    @NativeMethods
    interface Natives {
        boolean recordVisit(
                @JniType("std::string") String directory,
                @JniType("GURL") GURL url,
                @JniType("std::optional<std::u16string>") @Nullable String title,
                @JniType("std::optional<std::string>") @Nullable String appId,
                boolean forwardOrBack,
                long visitTimeUs);

        void setPageTitle(
                @JniType("std::string") String directory,
                @JniType("GURL") GURL url,
                @JniType("std::u16string") String title);

        void setPageFavicon(
                @JniType("std::string") String directory,
                @JniType("GURL") GURL url,
                Bitmap favicon);

        void getPageTitleForUrl(
                @JniType("std::string") String directory,
                @JniType("GURL") GURL url,
                Callback<String> callback);

        long observeDeletions(
                @JniType("std::string") String directory,
                LocalProfileHistory.DeletionObserver observer);

        void stopObservingDeletions(long observationHandle);

        void clearHistory(
                @JniType("std::string") String directory,
                int timePeriod,
                @JniType("base::OnceClosure") Runnable onComplete);

        void getHistorySummary(
                @JniType("std::string") String directory,
                int timePeriod,
                @JniType("base::OnceCallback<void(std::u16string)>") Callback<String> callback);

        void getDomainVisits(
                @JniType("std::string") String directory,
                int timePeriod,
                Callback<LocalProfileHistory.DomainVisits> callback);
    }
}

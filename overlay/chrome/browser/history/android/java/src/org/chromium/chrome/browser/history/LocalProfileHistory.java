package org.chromium.chrome.browser.history;

import android.graphics.Bitmap;

import org.chromium.base.Callback;
import org.chromium.base.ThreadUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.url.GURL;

import java.io.File;
import java.util.List;
import java.util.Map;

@NullMarked
public final class LocalProfileHistory {
    public interface Provider {
        boolean recordVisit(
                File directory,
                GURL url,
                @Nullable String title,
                @Nullable String appId,
                boolean forwardOrBack);

        void setPageTitle(File directory, GURL url, String title);

        void setPageFavicon(File directory, GURL url, Bitmap favicon);

        void getPageTitleForUrl(File directory, GURL url, Callback<String> callback);

        Session openSession(File directory, Observer observer);

        Runnable observeDeletions(File directory, DeletionObserver observer);

        void clearHistory(File directory, int timePeriod, Runnable onComplete);

        void getHistorySummary(File directory, int timePeriod, Callback<String> callback);

        void getDomainVisits(File directory, int timePeriod, Callback<DomainVisits> callback);
    }

    public interface DeletionObserver {
        void onURLsDeleted(String[] urls, boolean validTimeRange, boolean allTime);
    }

    public record Entry(
            GURL url,
            String domain,
            String title,
            @Nullable String appId,
            long mostRecentTimeMs,
            Map<GURL, long[]> timestamps,
            boolean blocked,
            boolean actorVisit) {}

    public record TimePeriod(int id, String label, long beginTimeMs, long endTimeMs) {}

    public record DomainVisits(String lastVisitedDomain, int domainCount) {}

    public interface Observer {
        void onQueryComplete(List<Entry> items, boolean hasMore);

        void onQueryAppsComplete(List<String> appIds);

        void onRemoveComplete(boolean succeeded);

        void onHistoryDeleted();

        void onOtherFormsOfHistory(boolean available);
    }

    public interface Session {
        void destroy();

        void queryHistory(String query, QueryOptions options);

        void queryHistoryContinuation();

        void queryApps();

        List<TimePeriod> getTimePeriods();

        void getLastVisitToHostBeforeRecentNavigations(String host, Callback<Long> callback);

        void markItemForRemoval(GURL url, @Nullable String appId, Map<GURL, long[]> timestamps);

        void removeItems(boolean allowed);
    }

    private static @Nullable Provider sProvider;

    private LocalProfileHistory() {}

    public static boolean isInstalled() {
        ThreadUtils.checkUiThread();
        return sProvider != null;
    }

    public static void install(Provider provider) {
        ThreadUtils.checkUiThread();
        if (sProvider != null && sProvider != provider) {
            throw new IllegalStateException("Local profile history is already installed");
        }
        sProvider = provider;
    }

    public static Provider get() {
        ThreadUtils.checkUiThread();
        if (sProvider == null) {
            throw new IllegalStateException("Local profile history is unavailable");
        }
        return sProvider;
    }
}

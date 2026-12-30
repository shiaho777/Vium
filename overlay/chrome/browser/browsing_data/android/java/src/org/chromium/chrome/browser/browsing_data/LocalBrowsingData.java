package org.chromium.chrome.browser.browsing_data;

import org.chromium.base.Callback;
import org.chromium.base.ThreadUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.List;

@NullMarked
public final class LocalBrowsingData {
    public record SiteData(String origin, long knownStorageBytes) {}

    public interface Provider {
        default boolean supportsSiteDataDeletion() {
            return false;
        }

        default void getSiteData(@Nullable String profileId, @Nullable String offTheRecordId,
                Callback<List<SiteData>> callback) {
            callback.onResult(List.of());
        }

        default boolean clearSiteData(@Nullable String profileId, @Nullable String offTheRecordId,
                String host, Runnable onComplete) {
            return false;
        }

        boolean clearProfileData(
                @Nullable String profileId, @Nullable String offTheRecordId,
                boolean siteData, boolean cache, java.util.function.BiConsumer<Boolean, Boolean> onComplete);

        void clearSiteSettings(
                @Nullable String profileId,
                @Nullable String offTheRecordId,
                long beginInclusiveMillis,
                long endExclusiveMillis);

        String getSiteSettingsSummary(
                @Nullable String profileId, long beginInclusiveMillis, long endExclusiveMillis);

        String formatTabsSummary(int tabCount, int windowCount);

        default void clearShareHistory(String profileName, long beginMillis, long endMillis,
                Callback<Boolean> onComplete) {
            onComplete.onResult(true);
        }
    }

    private static @Nullable Provider sProvider;

    private LocalBrowsingData() {}

    public static void install(Provider provider) {
        ThreadUtils.checkUiThread();
        if (sProvider != null && sProvider != provider) {
            throw new IllegalStateException("Local browsing data provider is already installed");
        }
        sProvider = provider;
    }

    public static boolean supportsSiteDataDeletion() {
        ThreadUtils.checkUiThread();
        return sProvider != null && sProvider.supportsSiteDataDeletion();
    }

    static void getSiteData(@Nullable String profileId, @Nullable String offTheRecordId,
            Callback<List<SiteData>> callback) {
        ThreadUtils.checkUiThread();
        if (sProvider == null) {
            callback.onResult(List.of());
        } else {
            sProvider.getSiteData(profileId, offTheRecordId, callback);
        }
    }

    static boolean clearSiteData(@Nullable String profileId, @Nullable String offTheRecordId,
            String host, Runnable onComplete) {
        ThreadUtils.checkUiThread();
        return sProvider != null
                && sProvider.clearSiteData(profileId, offTheRecordId, host, onComplete);
    }

    static boolean clearProfileData(
            @Nullable String profileId, @Nullable String offTheRecordId,
                boolean siteData, boolean cache, java.util.function.BiConsumer<Boolean, Boolean> onComplete) {
        ThreadUtils.checkUiThread();
        return sProvider != null
                && sProvider.clearProfileData(profileId, offTheRecordId, siteData, cache, onComplete);
    }

    static void clearShareHistory(String profileName, long beginMillis, long endMillis,
            Callback<Boolean> onComplete) {
        ThreadUtils.checkUiThread();
        if (sProvider == null) {
            onComplete.onResult(true);
        } else {
            sProvider.clearShareHistory(profileName, beginMillis, endMillis, onComplete);
        }
    }

    static boolean clearSiteSettings(
            @Nullable String profileId,
            @Nullable String offTheRecordId,
            long beginInclusiveMillis,
            long endExclusiveMillis) {
        ThreadUtils.checkUiThread();
        if (sProvider == null) return false;
        sProvider.clearSiteSettings(
                profileId, offTheRecordId, beginInclusiveMillis, endExclusiveMillis);
        return true;
    }

    static String getSiteSettingsSummary(
            @Nullable String profileId, long beginInclusiveMillis, long endExclusiveMillis) {
        ThreadUtils.checkUiThread();
        if (sProvider == null) {
            throw new IllegalStateException("Local browsing data provider is unavailable");
        }
        return sProvider.getSiteSettingsSummary(
                profileId, beginInclusiveMillis, endExclusiveMillis);
    }

    static String formatTabsSummary(int tabCount, int windowCount) {
        ThreadUtils.checkUiThread();
        if (sProvider == null) {
            throw new IllegalStateException("Local browsing data provider is unavailable");
        }
        return sProvider.formatTabsSummary(tabCount, windowCount);
    }
}

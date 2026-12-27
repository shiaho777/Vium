package org.chromium.chrome.browser.download;

import org.chromium.base.ResettersForTesting;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.download.items.OfflineContentAggregatorFactory;

import java.util.function.BiConsumer;

@NullMarked
public class DownloadStartupUtils {
    private static @Nullable BiConsumer<Boolean, Boolean> sInitializerForTesting;

    public static void setInitializerForTesting(BiConsumer<Boolean, Boolean> initializer) {
        var previous = sInitializerForTesting;
        sInitializerForTesting = initializer;
        ResettersForTesting.register(() -> sInitializerForTesting = previous);
    }

    public static void ensureDownloadSystemInitialized(
            boolean isFullBrowserStarted, boolean isOffTheRecord) {
        if (sInitializerForTesting != null) {
            sInitializerForTesting.accept(isFullBrowserStarted, isOffTheRecord);
            return;
        }
        OfflineContentAggregatorFactory.get();
    }
}

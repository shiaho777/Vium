package org.chromium.chrome.browser.base;

import android.os.SystemClock;

import org.chromium.base.CommandLine;
import org.chromium.base.ContextUtils;
import org.chromium.base.metrics.RecordHistogram;
import org.chromium.build.BuildConfig;
import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.init.InitializeFeatureList;
import org.chromium.components.variations.VariationsSwitches;
import org.chromium.components.variations.firstrun.VariationsSeedFetcher;

@NullMarked
final class EarlyFeatureInitialization {
    private EarlyFeatureInitialization() {}

    static void initialize() {
        if (BuildConfig.IS_FOR_TEST) {
            ContextUtils.sDoFeatureListInitHookForTesting =
                    () -> {
                        if (CommandLine.getInstance()
                                .hasSwitch(VariationsSwitches.VARIATIONS_SERVER_URL)) {
                            InitializeFeatureList.initializeLocalState();
                        } else {
                            InitializeFeatureList.initializeFeatureList();
                        }
                    };
        } else if ((BuildConfig.IS_CHROME_BRANDED
                        || CommandLine.getInstance()
                                .hasSwitch(VariationsSwitches.VARIATIONS_SERVER_URL))
                && VariationsSeedFetcher.shouldFetchSeed()) {
            InitializeFeatureList.initializeLocalState();
        } else {
            long startTimeMs = SystemClock.uptimeMillis();
            InitializeFeatureList.initializeFeatureList();
            long endTimeMs = SystemClock.uptimeMillis();
            RecordHistogram.recordTimesHistogram(
                    "Startup.Android.InitializeFeatureListTime", endTimeMs - startTimeMs);
        }
    }
}

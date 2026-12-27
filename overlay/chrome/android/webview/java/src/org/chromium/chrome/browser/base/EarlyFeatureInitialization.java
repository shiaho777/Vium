package org.chromium.chrome.browser.base;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.app.flags.LocalFeatureDefaults;

@NullMarked
final class EarlyFeatureInitialization {
    private EarlyFeatureInitialization() {}

    static void initialize() {
        LocalFeatureDefaults.install();
    }
}

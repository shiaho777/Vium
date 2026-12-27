package org.chromium.chrome.browser.app.flags;

import org.chromium.base.FeatureMap;
import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.flags.ChromeFeatureList;
import org.chromium.chrome.browser.flags.ChromeFeatureMap;

@NullMarked
public final class LocalFeatureDefaults {
    private static final Object sLock = new Object();
    private static boolean sInstalled;

    private LocalFeatureDefaults() {}

    public static void install() {
        synchronized (sLock) {
            if (sInstalled) return;
            var defaults = ComponentFeatureDefaults.create();
            var chrome = ChromeFeatureMap.getLocalFeatureValues();
            defaults.put(
                    ChromeFeatureMap.class.getSimpleName(),
                    new FeatureMap.LocalFeatureValues(
                            name -> switch (name) {
                                case ChromeFeatureList.SAFETY_HUB_LOCAL_PASSWORDS_MODULE,
                                        ChromeFeatureList.SAFETY_HUB_WEAK_AND_REUSED_PASSWORDS -> true;
                                default -> chrome.flags().apply(name);
                            },
                            chrome.params()));
            FeatureMap.installLocalDefaults(defaults);
            sInstalled = true;
        }
    }
}

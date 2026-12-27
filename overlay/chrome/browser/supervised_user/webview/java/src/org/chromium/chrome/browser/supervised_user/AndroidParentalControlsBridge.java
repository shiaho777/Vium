package org.chromium.chrome.browser.supervised_user;

import org.chromium.build.annotations.NullMarked;
import org.chromium.components.supervised_user.ContentFiltersSettings;

@NullMarked
public final class AndroidParentalControlsBridge {
    public static boolean isSupervisedLocally() {
        return ContentFiltersSettings.isDeviceSupervised();
    }

    private AndroidParentalControlsBridge() {}
}

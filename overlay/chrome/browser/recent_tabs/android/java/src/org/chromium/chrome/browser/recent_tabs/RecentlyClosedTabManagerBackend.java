package org.chromium.chrome.browser.recent_tabs;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.tabmodel.TabModelSelector;

@NullMarked
final class RecentlyClosedTabManagerBackend {
    private RecentlyClosedTabManagerBackend() {}

    static RecentlyClosedTabManager create(Profile profile, TabModelSelector selector) {
        return profile.isLocalProfile()
                ? new LocalRecentlyClosedTabManager(profile, selector)
                : new RecentlyClosedBridge(profile, selector);
    }
}

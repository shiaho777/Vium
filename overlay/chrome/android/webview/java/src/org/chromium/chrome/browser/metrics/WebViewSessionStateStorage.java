package org.chromium.chrome.browser.metrics;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.flags.ActivityType;
import org.chromium.chrome.browser.flags.ChromeSessionState;
import org.chromium.chrome.browser.preferences.Pref;
import org.chromium.chrome.browser.prefs.LocalStatePrefs;

@NullMarked
@ServiceImpl(ChromeSessionState.ActivityTypeStorage.class)
public final class WebViewSessionStateStorage implements ChromeSessionState.ActivityTypeStorage {
    @Override
    public void storeActivityType(@ActivityType int activityType) {
        LocalStatePrefs.get().setInteger(Pref.LAST_ACTIVITY_TYPE_PREF, activityType);
    }
}

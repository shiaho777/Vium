package org.chromium.chrome.browser.offlinepages;

import android.app.Activity;
import android.content.Context;

import org.chromium.base.ActivityState;
import org.chromium.base.ApplicationStatus;
import org.chromium.base.ResettersForTesting;
import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tabmodel.TabModelSelectorTabModelObserver;
import org.chromium.chrome.browser.ui.messages.snackbar.Snackbar;
import org.chromium.chrome.browser.ui.messages.snackbar.SnackbarManager;
import org.chromium.chrome.browser.ui.messages.snackbar.SnackbarManager.SnackbarController;

import java.util.HashMap;
import java.util.Map;

@NullMarked
final class OfflinePageUi {
    private static final Map<Activity, TabModelSelectorTabModelObserver> sTabModelObservers =
            new HashMap<>();
    private static int sSnackbarDurationMillis = 6_000;

    private OfflinePageUi() {}

    static void showReloadSnackbar(
            Context context, SnackbarManager manager, SnackbarController controller, int tabId) {
        if (tabId == Tab.INVALID_TAB_ID) return;
        var snackbar = Snackbar.make(
                        context.getString(R.string.offline_pages_viewing_offline_page),
                        controller,
                        Snackbar.TYPE_ACTION,
                        Snackbar.UMA_OFFLINE_PAGE_RELOAD)
                .setDefaultLines(false)
                .setAction(context.getString(R.string.reload), tabId);
        snackbar.setDuration(sSnackbarDurationMillis);
        manager.showSnackbar(snackbar);
    }

    static void trackClosures(Activity activity, TabModelSelectorTabModelObserver observer) {
        var previous = sTabModelObservers.put(activity, observer);
        if (previous != null) {
            previous.destroy();
            return;
        }
        ApplicationStatus.registerStateListenerForActivity(
                new ApplicationStatus.ActivityStateListener() {
                    @Override
                    public void onActivityStateChange(Activity activity, int newState) {
                        if (newState != ActivityState.DESTROYED) return;
                        var removed = sTabModelObservers.remove(activity);
                        if (removed != null) removed.destroy();
                        ApplicationStatus.unregisterActivityStateListener(this);
                    }
                },
                activity);
    }

    static void setSnackbarDurationForTesting(int durationMillis) {
        int previous = sSnackbarDurationMillis;
        sSnackbarDurationMillis = durationMillis;
        ResettersForTesting.register(() -> sSnackbarDurationMillis = previous);
    }
}

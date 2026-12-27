package org.chromium.chrome.browser.offlinepages;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.device.DeviceConditions;
import org.chromium.chrome.browser.download.OfflinePageRequestQueue;
import org.chromium.net.ConnectionType;

@NullMarked
public final class BackgroundSchedulerBridge {
    private BackgroundSchedulerBridge() {}

    public static boolean startScheduledProcessing(
            DeviceConditions conditions, Callback<Boolean> callback) {
        return conditions.getNetConnectionType() != ConnectionType.CONNECTION_NONE
                && OfflinePageRequestQueue.getInstance().start(callback);
    }

    public static boolean stopScheduledProcessing() {
        return OfflinePageRequestQueue.getInstance().stop();
    }
}

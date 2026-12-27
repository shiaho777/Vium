package org.chromium.content_public.browser;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;

import java.util.Map;

@NullMarked
public interface HostZoomPreferences {
    interface Provider {
        HostZoomPreferences getHostZoomPreferences();
    }

    Map<String, Double> getAllHostZoomLevels();

    double getZoomLevelForHost(String host);

    void setZoomLevelForHost(String host, double level);

    double getDefaultZoomLevel();

    void setDefaultZoomLevel(double level);

    long addZoomLevelObserver(Callback<SiteZoomInfo> callback);

    void removeZoomLevelObserver(long subscriptionKey);
}

package org.chromium.chrome.browser.profiles;

import org.json.JSONException;
import org.json.JSONObject;

import org.chromium.base.Callback;
import org.chromium.base.MathUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.components.prefs.PrefService;
import org.chromium.content_public.browser.HostZoomPreferences;
import org.chromium.content_public.browser.SiteZoomInfo;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@NullMarked
final class LocalHostZoomSettings implements HostZoomPreferences {
    static final String PREF = "page_zoom";

    private record ZoomLevels(double defaultLevel, Map<String, Double> hosts) {}

    private final PrefService mPrefs;
    private final @Nullable LocalHostZoomSettings mOriginal;
    private final long mOriginalSubscription;
    private final Map<Long, Callback<SiteZoomInfo>> mObservers = new HashMap<>();
    private long mNextSubscriptionKey = 1;
    private @Nullable ZoomLevels mPrivateLevels;

    LocalHostZoomSettings(PrefService prefs, @Nullable LocalHostZoomSettings original) {
        mPrefs = prefs;
        mOriginal = original;
        mPrivateLevels = original == null ? null : original.readLevels();
        mOriginalSubscription =
                original == null ? 0 : original.addZoomLevelObserver(this::onOriginalZoomChanged);
    }

    void destroy() {
        if (mOriginal != null) mOriginal.removeZoomLevelObserver(mOriginalSubscription);
        mObservers.clear();
    }

    private void onOriginalZoomChanged(SiteZoomInfo change) {
        if (change.host.isEmpty()) {
            setDefaultZoomLevel(change.zoomLevel);
        } else {
            setZoomLevelForHost(change.host, change.zoomLevel);
        }
    }

    @Override
    public Map<String, Double> getAllHostZoomLevels() {
        return readLevels().hosts();
    }

    @Override
    public double getZoomLevelForHost(String host) {
        var levels = readLevels();
        return levels.hosts().getOrDefault(host, levels.defaultLevel());
    }

    @Override
    public void setZoomLevelForHost(String host, double level) {
        if (host.isEmpty() || !Double.isFinite(level)) return;
        var levels = readLevels();
        double defaultLevel = levels.defaultLevel();
        if (sameLevel(levels.hosts().getOrDefault(host, defaultLevel), level)) return;
        if (sameLevel(level, defaultLevel)) {
            levels.hosts().remove(host);
        } else {
            levels.hosts().put(host, level);
        }
        if (saveLevels(levels)) {
            notifyObservers(host, levels.hosts().getOrDefault(host, defaultLevel));
        }
    }

    @Override
    public double getDefaultZoomLevel() {
        return readLevels().defaultLevel();
    }

    @Override
    public void setDefaultZoomLevel(double level) {
        if (!Double.isFinite(level)) return;
        var previous = readLevels();
        if (sameLevel(level, previous.defaultLevel())) return;
        previous.hosts().values().removeIf(hostLevel -> sameLevel(hostLevel, level));
        if (saveLevels(new ZoomLevels(level, previous.hosts()))) notifyObservers("", level);
    }

    @Override
    public long addZoomLevelObserver(Callback<SiteZoomInfo> callback) {
        long key = mNextSubscriptionKey++;
        mObservers.put(key, callback);
        return key;
    }

    @Override
    public void removeZoomLevelObserver(long subscriptionKey) {
        mObservers.remove(subscriptionKey);
    }

    private ZoomLevels readLevels() {
        var privateLevels = mPrivateLevels;
        if (privateLevels != null) {
            return new ZoomLevels(privateLevels.defaultLevel(), new HashMap<>(privateLevels.hosts()));
        }
        var levels = new HashMap<String, Double>();
        JSONObject stored;
        try {
            stored = new JSONObject(mPrefs.getString(PREF));
        } catch (JSONException invalid) {
            return new ZoomLevels(0, levels);
        }
        double defaultLevel = stored.optDouble("default", 0);
        if (!Double.isFinite(defaultLevel)) defaultLevel = 0;
        JSONObject entries = stored.optJSONObject("hosts");
        if (entries == null) return new ZoomLevels(defaultLevel, levels);
        var hosts = entries.keys();
        while (hosts.hasNext()) {
            String host = hosts.next();
            double level = entries.optDouble(host);
            if (!host.isEmpty() && Double.isFinite(level) && !sameLevel(level, defaultLevel)) {
                levels.put(host, level);
            }
        }
        return new ZoomLevels(defaultLevel, levels);
    }

    private boolean saveLevels(ZoomLevels levels) {
        if (mOriginal != null) {
            mPrivateLevels = levels;
            return true;
        }
        String serialized =
                new JSONObject(
                                Map.of(
                                        "default", levels.defaultLevel(),
                                        "hosts", new JSONObject(levels.hosts())))
                        .toString();
        mPrefs.setString(PREF, serialized);
        return serialized.equals(mPrefs.getString(PREF));
    }

    private void notifyObservers(String host, double level) {
        var change = new SiteZoomInfo(host, level);
        for (long key : List.copyOf(mObservers.keySet())) {
            var observer = mObservers.get(key);
            if (observer != null) observer.onResult(change);
        }
    }

    private static boolean sameLevel(double a, double b) {
        return Math.abs(a - b) < MathUtils.EPSILON;
    }
}

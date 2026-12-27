package org.chromium.components.prefs;

import android.content.SharedPreferences;

import org.chromium.base.Callback;
import org.chromium.base.Log;
import org.chromium.base.ObserverList;
import org.chromium.base.StrictModeContext;
import org.chromium.base.ThreadUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

@NullMarked
public final class LocalPrefService extends PrefService {
    private static final String TAG = "LocalPrefService";

    private final Map<String, Object> mDefaults;
    private final @Nullable SharedPreferences mStorage;
    private final @Nullable LocalPrefService mParent;
    private final Map<String, String> mOverrides = new HashMap<>();
    private final ObserverList<Callback<String>> mObservers = new ObserverList<>();
    private final Callback<String> mParentObserver = this::onParentPreferenceChange;
    private @Nullable Supplier<@Nullable PrefService> mNativeFallbackSupplier;
    private @Nullable PrefService mNativeFallback;

    public LocalPrefService(SharedPreferences storage, Map<String, Object> defaults) {
        super(0);
        mDefaults = Collections.unmodifiableMap(new HashMap<>(defaults));
        mStorage = storage;
        mParent = null;
    }

    private LocalPrefService(LocalPrefService parent) {
        super(0);
        mDefaults = parent.mDefaults;
        mStorage = null;
        mParent = parent;
        parent.addObserver(mParentObserver);
    }

    public void setNativeFallbackSupplier(Supplier<@Nullable PrefService> supplier) {
        ThreadUtils.assertOnUiThread();
        if (mParent != null || mNativeFallbackSupplier != null) {
            throw new IllegalStateException("Profile preferences already configured");
        }
        mNativeFallbackSupplier = supplier;
    }

    private @Nullable PrefService getNativeFallback() {
        if (mParent != null) return mParent.getNativeFallback();
        if (mNativeFallback == null && mNativeFallbackSupplier != null) {
            mNativeFallback = mNativeFallbackSupplier.get();
        }
        return mNativeFallback;
    }

    public boolean hasNativeFallback() {
        return getNativeFallback() != null;
    }

    @Nullable PrefService getNativePreference(String preference) {
        if (mDefaults.containsKey(preference)) return null;
        PrefService nativePrefs = getNativeFallback();
        return nativePrefs != null && nativePrefs.isRegisteredPreference(preference)
                ? nativePrefs : null;
    }

    public @Nullable PrefService getWritableNativePreference(String preference) {
        return mParent == null ? getNativePreference(preference) : null;
    }

    boolean shouldNotifyNativePreference(String preference) {
        return mParent == null || !mOverrides.containsKey(preference)
                || isManagedPreference(preference);
    }

    public LocalPrefService createOffTheRecordPrefs() {
        return new LocalPrefService(this);
    }

    public void destroyOffTheRecordPrefs() {
        ThreadUtils.assertOnUiThread();
        if (mParent == null) throw new IllegalStateException("Expected off-the-record preferences");
        mParent.removeObserver(mParentObserver);
        mOverrides.clear();
        mObservers.clear();
    }

    void addObserver(Callback<String> observer) {
        ThreadUtils.assertOnUiThread();
        mObservers.addObserver(observer);
    }

    void removeObserver(Callback<String> observer) {
        ThreadUtils.assertOnUiThread();
        mObservers.removeObserver(observer);
    }

    private void onParentPreferenceChange(String preference) {
        if (!mOverrides.containsKey(preference)) notifyObservers(preference);
    }

    private void notifyObservers(String preference) {
        for (Callback<String> observer : mObservers) observer.onResult(preference);
    }

    private <T> T getDefault(String preference, Class<T> type) {
        @Nullable Object value = mDefaults.get(preference);
        if (!type.isInstance(value)) {
            throw new IllegalArgumentException(
                    "No " + type.getSimpleName() + " pref: " + preference);
        }
        return type.cast(value);
    }

    private @Nullable String getOwnValue(String preference) {
        ThreadUtils.assertOnUiThread();
        if (mStorage == null) return mOverrides.get(preference);
        try (var ignored = StrictModeContext.allowDiskReads()) {
            return mStorage.getString(preference, null);
        }
    }

    private @Nullable String getUserValue(String preference) {
        @Nullable String ownValue = getOwnValue(preference);
        if (ownValue != null || mParent == null) return ownValue;
        return mParent.getUserValue(preference);
    }

    private void setUserValue(String preference, @Nullable String value) {
        @Nullable String previous = getOwnValue(preference);
        if (Objects.equals(previous, value)) return;
        if (mStorage != null) {
            try (var ignored = StrictModeContext.allowDiskWrites()) {
                if (!mStorage.edit().putString(preference, value).commit()) {
                    mStorage.edit().putString(preference, previous).apply();
                    Log.e(TAG, "Could not persist browser profile preferences");
                    return;
                }
            }
        } else if (value == null) {
            mOverrides.remove(preference);
        } else {
            mOverrides.put(preference, value);
        }
        notifyObservers(preference);
    }

    private <T> T getValue(String preference, Class<T> type, Function<String, T> parse,
            Function<PrefService, T> getNative) {
        PrefService nativePrefs = getNativePreference(preference);
        if (nativePrefs != null) {
            String override = mParent == null || nativePrefs.isManagedPreference(preference)
                    ? null : mOverrides.get(preference);
            return override == null ? getNative.apply(nativePrefs) : parse.apply(override);
        }
        T defaultValue = getDefault(preference, type);
        String value = getUserValue(preference);
        return value == null ? defaultValue : parse.apply(value);
    }

    private <T> void setValue(String preference, Class<T> type, T value,
            BiConsumer<PrefService, T> setNative) {
        PrefService nativePrefs = getNativePreference(preference);
        if (nativePrefs != null) {
            if (mParent == null) {
                setNative.accept(nativePrefs, value);
                return;
            }
            if (nativePrefs.isManagedPreference(preference)) return;
        } else {
            getDefault(preference, type);
        }
        setUserValue(preference, value.toString());
    }

    @Override
    public void clearPref(String preference) {
        PrefService nativePrefs = getNativePreference(preference);
        if (nativePrefs != null && mParent == null) {
            nativePrefs.clearPref(preference);
        } else {
            setUserValue(preference, null);
        }
    }

    @Override
    public boolean isRegisteredPreference(String preference) {
        return mDefaults.containsKey(preference) || getNativePreference(preference) != null;
    }

    @Override
    public boolean hasPrefPath(String preference) {
        PrefService nativePrefs = getNativePreference(preference);
        if (nativePrefs != null) {
            return mOverrides.containsKey(preference) || nativePrefs.hasPrefPath(preference);
        }
        return mDefaults.containsKey(preference) && getUserValue(preference) != null;
    }

    @Override
    public boolean getBoolean(String preference) {
        return getValue(preference, Boolean.class, Boolean::parseBoolean,
                prefs -> prefs.getBoolean(preference));
    }

    @Override
    public void setBoolean(String preference, boolean value) {
        setValue(preference, Boolean.class, value, (prefs, enabled) -> prefs.setBoolean(preference, enabled));
    }

    @Override
    public int getInteger(String preference) {
        return getValue(preference, Integer.class, Integer::parseInt,
                prefs -> prefs.getInteger(preference));
    }

    @Override
    public void setInteger(String preference, int value) {
        setValue(preference, Integer.class, value, (prefs, integer) -> prefs.setInteger(preference, integer));
    }

    @Override
    public double getDouble(String preference) {
        return getValue(preference, Double.class, Double::parseDouble,
                prefs -> prefs.getDouble(preference));
    }

    @Override
    public void setDouble(String preference, double value) {
        setValue(preference, Double.class, value, (prefs, decimal) -> prefs.setDouble(preference, decimal));
    }

    @Override
    public long getLong(String preference) {
        return getValue(preference, Long.class, Long::parseLong, prefs -> prefs.getLong(preference));
    }

    @Override
    public void setLong(String preference, long value) {
        setValue(preference, Long.class, value, (prefs, number) -> prefs.setLong(preference, number));
    }

    @Override
    public String getString(String preference) {
        return getValue(preference, String.class, Function.identity(), prefs -> prefs.getString(preference));
    }

    @Override
    public void setString(String preference, String value) {
        setValue(preference, String.class, value, (prefs, text) -> prefs.setString(preference, text));
    }

    @Override
    public boolean isManagedPreference(String preference) {
        PrefService nativePrefs = getNativePreference(preference);
        return nativePrefs != null && nativePrefs.isManagedPreference(preference);
    }

    @Override
    public boolean hasRecommendation(String preference) {
        PrefService nativePrefs = getNativePreference(preference);
        return nativePrefs != null && nativePrefs.hasRecommendation(preference);
    }

    @Override
    public boolean isFollowingRecommendation(String preference) {
        PrefService nativePrefs = getNativePreference(preference);
        return nativePrefs != null && !mOverrides.containsKey(preference)
                && nativePrefs.isFollowingRecommendation(preference);
    }

    @Override
    public boolean isRecommendedPreference(String preference) {
        PrefService nativePrefs = getNativePreference(preference);
        return nativePrefs != null && !mOverrides.containsKey(preference)
                && nativePrefs.isRecommendedPreference(preference);
    }

    @Override
    public boolean isDefaultValuePreference(String preference) {
        PrefService nativePrefs = getNativePreference(preference);
        if (nativePrefs != null) {
            return !mOverrides.containsKey(preference) && nativePrefs.isDefaultValuePreference(preference);
        }
        return mDefaults.containsKey(preference) && !hasPrefPath(preference);
    }
}

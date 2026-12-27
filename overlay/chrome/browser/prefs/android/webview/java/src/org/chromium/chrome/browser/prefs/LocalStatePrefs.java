package org.chromium.chrome.browser.prefs;

import android.content.Context;
import android.content.SharedPreferences;

import org.chromium.base.ContextUtils;
import org.chromium.base.Log;
import org.chromium.base.PathUtils;
import org.chromium.base.ResettersForTesting;
import org.chromium.base.StrictModeContext;
import org.chromium.base.ThreadUtils;
import org.chromium.build.BuildConfig;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.glic.GlicPrefNames;
import org.chromium.chrome.browser.preferences.Pref;
import org.chromium.components.prefs.LocalPrefService;
import org.chromium.components.prefs.PrefService;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

@NullMarked
public class LocalStatePrefs {
    private static final String TAG = "LocalStatePrefs";
    private static final String LEGACY_STATE_IMPORTED = "chromium_local_state_imported";
    private static final Map<String, Object> DEFAULTS = new HashMap<>();

    static {
        DEFAULTS.put(Pref.APP_RATING_POLICY_ENABLED, true);
        DEFAULTS.put(Pref.CLOUD_REPORTING_ENABLED, false);
        DEFAULTS.put(Pref.DNS_OVER_HTTPS_MODE, "");
        DEFAULTS.put(Pref.DNS_OVER_HTTPS_TEMPLATES, "");
        DEFAULTS.put(Pref.EULA_ACCEPTED, false);
        DEFAULTS.put(Pref.FORCE_BROWSER_SIGNIN, false);
        DEFAULTS.put(Pref.IS_OMNIBOX_IN_BOTTOM_POSITION, false);
        DEFAULTS.put(Pref.LAST_ACTIVITY_TYPE_PREF, -1);
        DEFAULTS.put(Pref.METRICS_REPORTING_ENABLED, false);
        DEFAULTS.put(Pref.PROMOTIONS_ENABLED, true);
        DEFAULTS.put(Pref.TOS_DIALOG_BEHAVIOR, 0);
        DEFAULTS.put(GlicPrefNames.GLIC_LAUNCHER_ENABLED, false);
        DEFAULTS.put(GlicPrefNames.GLIC_LAUNCHER_HOTKEY, "Alt+G");
    }

    private static @Nullable PrefService sPrefService;

    public static PrefService get() {
        ThreadUtils.assertOnUiThread();
        if (sPrefService == null) {
            Context context = ContextUtils.getApplicationContext();
            SharedPreferences storage =
                    context.getSharedPreferences("vium_local_state", Context.MODE_PRIVATE);
            if (!BuildConfig.IS_ROBOLECTRIC) importChromiumLocalState(storage);
            sPrefService = new LocalPrefService(storage, DEFAULTS);
            if (BuildConfig.IS_ROBOLECTRIC) {
                ResettersForTesting.register(() -> sPrefService = null);
            }
        }
        return sPrefService;
    }

    private static void importChromiumLocalState(SharedPreferences storage) {
        try (var ignored = StrictModeContext.allowDiskReads()) {
            if (storage.getBoolean(LEGACY_STATE_IMPORTED, false)) return;
            Path path = Paths.get(PathUtils.getDataDirectory(), "Local State");
            JSONObject state =
                    new JSONObject(new String(Files.readAllBytes(path), StandardCharsets.UTF_8));
            SharedPreferences.Editor editor = storage.edit();
            DEFAULTS.forEach(
                    (name, defaultValue) -> {
                        if (storage.contains(name)) return;
                        @Nullable Object value = getLegacyPreference(state, name);
                        if (value != null && defaultValue.getClass().isInstance(value)) {
                            editor.putString(name, value.toString());
                        }
                    });
            editor.putBoolean(LEGACY_STATE_IMPORTED, true).apply();
        } catch (NoSuchFileException e) {
            return;
        } catch (IOException | JSONException e) {
            Log.w(TAG, "Could not import Chromium local preferences");
        }
    }

    private static @Nullable Object getLegacyPreference(JSONObject state, String name) {
        @Nullable Object value = state;
        for (String part : name.split("\\.")) {
            if (!(value instanceof JSONObject object)) return null;
            value = object.opt(part);
        }
        return value;
    }
}

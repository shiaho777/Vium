package org.chromium.chrome.browser.profiles;

import android.content.Context;
import android.content.SharedPreferences;

import org.chromium.base.Callback;
import org.chromium.base.StrictModeContext;
import org.chromium.base.ThreadUtils;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.browsing_data.BrowsingDataPref;
import org.chromium.chrome.browser.browsing_data.TimePeriod;
import org.chromium.chrome.browser.preferences.Pref;
import org.chromium.components.prefs.LocalPrefService;
import org.chromium.components.prefs.PrefService;
import org.chromium.content_public.browser.HostZoomPreferences;
import org.chromium.google_apis.gaia.GaiaId;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@NullMarked
final class LocalProfileManager {
    static final String DEFAULT_PROFILE = "Default";

    private static final String PREFS_NAME = "vium_browser_profiles";
    private static final String PROFILE_PREFS_PREFIX = "vium_browser_preferences_";
    private static final String PROFILES = "profiles";
    private static final String LAST_USED = "last_used";
    private static final String NEXT_PROFILE_NUMBER = "next_profile_number";
    private static final String CREATION_TIME_PREFIX = "creation_time:";
    private static final String NAME_PREFIX = "name:";
    private static final String LANGUAGE_PREFS_MIGRATED = "vium.language_preferences_migrated";
    private static final Map<String, Object> PROFILE_PREF_DEFAULTS = new HashMap<>();

    static {
        PROFILE_PREF_DEFAULTS.put(Pref.ALLOW_DELETING_BROWSER_HISTORY, true);
        PROFILE_PREF_DEFAULTS.put(Pref.BOTTOM_OMNIBOX_EVER_USED, false);
        PROFILE_PREF_DEFAULTS.put(Pref.CAN_MAKE_PAYMENT_ENABLED, true);
        PROFILE_PREF_DEFAULTS.put(Pref.CARET_BROWSING_ENABLED, false);
        PROFILE_PREF_DEFAULTS.put(Pref.DESKTOP_SITE_WINDOW_SETTING_ENABLED, false);
        PROFILE_PREF_DEFAULTS.put(Pref.HOME_PAGE, "");
        PROFILE_PREF_DEFAULTS.put(Pref.HOME_PAGE_IS_NEW_TAB_PAGE, true);
        PROFILE_PREF_DEFAULTS.put(Pref.INCOGNITO_REAUTHENTICATION_FOR_ANDROID, false);
        PROFILE_PREF_DEFAULTS.put(Pref.PREVENT_URL_ELISIONS_IN_OMNIBOX, false);
        PROFILE_PREF_DEFAULTS.put(Pref.NETWORK_PREDICTION_OPTIONS, 1);
        PROFILE_PREF_DEFAULTS.put(Pref.SAVING_BROWSER_HISTORY_DISABLED, false);
        PROFILE_PREF_DEFAULTS.put(Pref.SHOW_CARET_BROWSING_DIALOG, true);
        PROFILE_PREF_DEFAULTS.put(Pref.SHOW_HOME_BUTTON, false);
        PROFILE_PREF_DEFAULTS.put(Pref.VIRTUAL_KEYBOARD_RESIZES_LAYOUT_BY_DEFAULT, false);
        PROFILE_PREF_DEFAULTS.put(LocalHostZoomSettings.PREF, "{}");
        PROFILE_PREF_DEFAULTS.put(BrowsingDataPref.CLOSE_TABS, false);
        PROFILE_PREF_DEFAULTS.put(BrowsingDataPref.DELETE_BROWSING_HISTORY, true);
        PROFILE_PREF_DEFAULTS.put(BrowsingDataPref.DELETE_CACHE, true);
        PROFILE_PREF_DEFAULTS.put(BrowsingDataPref.DELETE_COOKIES, true);
        PROFILE_PREF_DEFAULTS.put(BrowsingDataPref.DELETE_DOWNLOAD_HISTORY, true);
        PROFILE_PREF_DEFAULTS.put(BrowsingDataPref.DELETE_FORM_DATA, false);
        PROFILE_PREF_DEFAULTS.put(BrowsingDataPref.DELETE_HOSTED_APPS_DATA, false);
        PROFILE_PREF_DEFAULTS.put(BrowsingDataPref.DELETE_PASSWORDS, false);
        PROFILE_PREF_DEFAULTS.put(BrowsingDataPref.DELETE_SITE_SETTINGS, false);
        PROFILE_PREF_DEFAULTS.put(BrowsingDataPref.DELETE_SKILLS, false);
        PROFILE_PREF_DEFAULTS.put(BrowsingDataPref.DELETE_TIME_PERIOD, TimePeriod.LAST_HOUR);
        PROFILE_PREF_DEFAULTS.put(BrowsingDataPref.QUICK_DELETE_EVER_USED, false);
    }

    private final Context mContext;
    private final SharedPreferences mPreferences;
    private final File mProfileDirectory;
    private final Map<String, LocalProfile> mRegularProfiles = new LinkedHashMap<>();
    private final ProfileAttributesStorage mAttributes = new LocalProfileAttributesStorage();
    private volatile LocalProfile mLastUsed;
    private int mNextProfileNumber;

    LocalProfileManager(Context context) {
        ThreadUtils.assertOnUiThread();
        mContext = context;
        mPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        mProfileDirectory = new File(context.getFilesDir(), "profiles");
        @Nullable String lastUsedId;
        try (var ignored = StrictModeContext.allowDiskReads()) {
            Set<String> stored = mPreferences.getStringSet(PROFILES, Collections.emptySet());
            if (stored != null) {
                for (String id : stored) {
                    if (DEFAULT_PROFILE.equals(id) || id.matches("Profile [1-9][0-9]*")) {
                        long created = mPreferences.getLong(CREATION_TIME_PREFIX + id, 0);
                        mRegularProfiles.put(id, createRegularProfile(id, created));
                    }
                }
            }
            lastUsedId = mPreferences.getString(LAST_USED, DEFAULT_PROFILE);
            mNextProfileNumber = Math.max(1, mPreferences.getInt(NEXT_PROFILE_NUMBER, 1));
        }
        LocalProfile initial = mRegularProfiles.get(DEFAULT_PROFILE);
        if (initial == null) {
            initial = createRegularProfile(DEFAULT_PROFILE, System.currentTimeMillis());
            if (!saveNewProfile(initial, DEFAULT_PROFILE, mNextProfileNumber)) {
                throw new IllegalStateException("Could not save the default browser profile");
            }
        }
        LocalProfile lastUsed = mRegularProfiles.get(lastUsedId);
        mLastUsed = lastUsed == null ? initial : lastUsed;
    }

    void notifyProfilesLoaded() {
        Profile first = mLastUsed;
        List<Profile> profiles = getLoadedProfiles();
        ProfileManager.onProfileAdded(first);
        for (Profile profile : profiles) {
            if (profile != first) ProfileManager.onProfileAdded(profile);
        }
    }

    Profile getLastUsedRegularProfile() {
        ThreadUtils.assertOnUiThread();
        return mLastUsed;
    }

    String getLastUsedProfileBaseName() {
        return mLastUsed.getBaseName();
    }

    List<Profile> getLoadedProfiles() {
        ThreadUtils.assertOnUiThread();
        return new ArrayList<>(mRegularProfiles.values());
    }

    @Nullable
    Profile findRegularProfile(String baseName) {
        ThreadUtils.assertOnUiThread();
        return mRegularProfiles.get(baseName);
    }

    ProfileAttributesStorage getAttributesStorage() {
        return mAttributes;
    }

    void createProfileAsync(String name, Callback<@Nullable Profile> initializedCallback) {
        PostTask.postTask(
                TaskTraits.UI_DEFAULT, () -> initializedCallback.onResult(createProfile(name)));
    }

    @Nullable
    Profile createProfile(String name) {
        ThreadUtils.assertOnUiThread();
        if (name.codePoints().allMatch(Character::isWhitespace)) return null;
        int number = mNextProfileNumber;
        while (number < Integer.MAX_VALUE && mRegularProfiles.containsKey("Profile " + number)) {
            number++;
        }
        if (number == Integer.MAX_VALUE) return null;
        String id = "Profile " + number;
        LocalProfile profile = createRegularProfile(id, System.currentTimeMillis());
        if (!saveNewProfile(profile, name, number + 1)) return null;
        mAttributes.onProfileAdded(profile.mDirectory);
        ProfileManager.onProfileAdded(profile);
        return profile;
    }

    void activate(Profile profile) {
        ThreadUtils.assertOnUiThread();
        LocalProfile local = requireLocalProfile(profile).getOriginalProfile();
        if (local == mLastUsed) return;
        try (var ignored = StrictModeContext.allowDiskWrites()) {
            if (!mPreferences.edit().putString(LAST_USED, local.getBaseName()).commit()) {
                mPreferences.edit().putString(LAST_USED, mLastUsed.getBaseName()).apply();
                return;
            }
        }
        mLastUsed = local;
    }

    void destroyOffTheRecordProfile(Profile profile) {
        ThreadUtils.assertOnUiThread();
        LocalProfile local = requireLocalProfile(profile);
        OtrProfileId privateId = local.getOtrProfileId();
        if (privateId == null) {
            throw new IllegalArgumentException("The regular profile is stored on this device");
        }
        if (local.getOriginalProfile().mOffTheRecordProfiles.remove(privateId, local)) {
            try {
                local.notifyWillBeDestroyed();
            } finally {
                local.mHostZoomSettings.destroy();
                local.mPrefs.destroyOffTheRecordPrefs();
            }
        }
    }

    private LocalProfile createRegularProfile(String id, long created) {
        SharedPreferences prefs =
                mContext.getSharedPreferences(PROFILE_PREFS_PREFIX + id, Context.MODE_PRIVATE);
        LocalProfile profile = new LocalProfile(
                id,
                new File(mProfileDirectory, id).getAbsolutePath(),
                created,
                null,
                null,
                new LocalPrefService(prefs, PROFILE_PREF_DEFAULTS));
        profile.mPrefs.setNativeFallbackSupplier(() -> {
            var provider = ProfileManager.LocalNativePreferenceProvider.INSTANCE;
            if (provider == null) return null;
            PrefService nativePrefs = provider.getNativePreferences(profile);
            if (nativePrefs != null && !nativePrefs.getBoolean(LANGUAGE_PREFS_MIGRATED)) {
                try (var ignored = StrictModeContext.allowDiskReads()) {
                    String languages = prefs.getString(Pref.ACCEPT_LANGUAGES, "");
                    if (languages != null && !languages.isEmpty()) {
                        nativePrefs.setString(Pref.SELECTED_LANGUAGES, languages);
                    }
                    if (prefs.getBoolean(Pref.APP_LANGUAGE_PROMPT_SHOWN, false)) {
                        nativePrefs.setBoolean(Pref.APP_LANGUAGE_PROMPT_SHOWN, true);
                    }
                }
                nativePrefs.setBoolean(LANGUAGE_PREFS_MIGRATED, true);
            }
            return nativePrefs;
        });
        return profile;
    }

    private LocalProfile requireLocalProfile(Profile profile) {
        if (!(profile instanceof LocalProfile local)
                || mRegularProfiles.get(local.getBaseName()) != local.getOriginalProfile()) {
            throw new IllegalArgumentException("Profile belongs to a different browser");
        }
        return local;
    }

    private boolean saveNewProfile(LocalProfile profile, String name, int nextProfileNumber) {
        String id = profile.getBaseName();
        var profiles = new HashSet<>(mRegularProfiles.keySet());
        profiles.add(id);
        try (var ignored = StrictModeContext.allowDiskWrites()) {
            if (!mPreferences
                    .edit()
                    .putStringSet(PROFILES, profiles)
                    .putString(NAME_PREFIX + id, name)
                    .putLong(CREATION_TIME_PREFIX + id, profile.getCreationTime())
                    .putInt(NEXT_PROFILE_NUMBER, nextProfileNumber)
                    .commit()) {
                mPreferences
                        .edit()
                        .remove(NAME_PREFIX + id)
                        .remove(CREATION_TIME_PREFIX + id)
                        .putStringSet(PROFILES, new HashSet<>(mRegularProfiles.keySet()))
                        .putInt(NEXT_PROFILE_NUMBER, mNextProfileNumber)
                        .apply();
                return false;
            }
        }
        mNextProfileNumber = nextProfileNumber;
        mRegularProfiles.put(id, profile);
        return true;
    }

    File getOriginalProfileDirectory(Profile profile) {
        LocalProfile regular = requireLocalProfile(profile).getOriginalProfile();
        return new File(regular.mDirectory);
    }

    private final class LocalProfileAttributesStorage extends ProfileAttributesStorage {
        @Override
        List<ProfileAttributesEntry> getAllProfilesAttributes() {
            var entries = new ArrayList<ProfileAttributesEntry>(mRegularProfiles.size());
            for (LocalProfile profile : mRegularProfiles.values()) {
                entries.add(
                        new ProfileAttributesEntry(profile.mDirectory) {
                            @Override
                            @Nullable
                            GaiaId getGaiaId() {
                                return null;
                            }

                            @Override
                            boolean isOmitted() {
                                return false;
                            }
                        });
            }
            return entries;
        }
    }

    private static final class LocalProfile extends Profile
            implements PrefService.Provider, HostZoomPreferences.Provider {
        private final @Nullable LocalProfile mOriginal;
        private final String mDirectory;
        private final long mCreationTime;
        private final ProfileKey mProfileKey;
        private final LocalPrefService mPrefs;
        private final LocalHostZoomSettings mHostZoomSettings;
        private final @Nullable String mOffTheRecordSessionId;
        private final Map<OtrProfileId, LocalProfile> mOffTheRecordProfiles = new HashMap<>();

        LocalProfile(
                String id,
                String directory,
                long creationTime,
                @Nullable LocalProfile original,
                @Nullable OtrProfileId privateId,
                LocalPrefService prefs) {
            super(0, privateId, isIncognitoBranded(privateId), id);
            mOriginal = original;
            mDirectory = directory;
            mCreationTime = creationTime;
            mProfileKey =
                    ProfileKey.createLocal(
                            directory, original == null ? null : original.mProfileKey);
            mPrefs = prefs;
            mHostZoomSettings =
                    new LocalHostZoomSettings(
                            prefs, original == null ? null : original.mHostZoomSettings);
            mOffTheRecordSessionId = privateId == null ? null : UUID.randomUUID().toString();
        }

        private static boolean isIncognitoBranded(@Nullable OtrProfileId privateId) {
            return privateId != null && (privateId.isPrimaryOtrId() || privateId.isIncognitoCCId());
        }

        @Override
        public boolean isLocalProfile() {
            return true;
        }

        @Override
        public LocalProfile getOriginalProfile() {
            return mOriginal == null ? this : mOriginal;
        }

        @Override
        public long getCreationTime() {
            return mCreationTime;
        }

        @Override
        public boolean isInitialProfile() {
            return !isOffTheRecord() && DEFAULT_PROFILE.equals(getBaseName());
        }

        @Override
        public @Nullable Profile getOffTheRecordProfile(OtrProfileId id, boolean createIfNeeded) {
            ThreadUtils.assertOnUiThread();
            if (shutdownStarted()) return null;
            LocalProfile original = getOriginalProfile();
            if (!createIfNeeded) return original.mOffTheRecordProfiles.get(id);
            return original.mOffTheRecordProfiles.computeIfAbsent(
                    id,
                    key ->
                            new LocalProfile(
                                    getBaseName(),
                                    original.mDirectory,
                                    System.currentTimeMillis(),
                                    original,
                                    key,
                                    original.mPrefs.createOffTheRecordPrefs()));
        }

        @Override
        public @Nullable Profile getPrimaryOtrProfile(boolean createIfNeeded) {
            return getOffTheRecordProfile(OtrProfileId.getPrimaryOtrProfileId(), createIfNeeded);
        }

        @Override
        public boolean hasOffTheRecordProfile(OtrProfileId id) {
            return getOffTheRecordProfile(id, false) != null;
        }

        @Override
        public boolean hasPrimaryOtrProfile() {
            return getPrimaryOtrProfile(false) != null;
        }

        @Override
        public ProfileKey getProfileKey() {
            return mProfileKey;
        }

        @Override
        public PrefService getPrefService() {
            return mPrefs;
        }

        @Override
        public boolean arePrefsLoaded() {
            return mPrefs.hasNativeFallback();
        }

        @Override
        public HostZoomPreferences getHostZoomPreferences() {
            return mHostZoomSettings;
        }

        @Override
        public @Nullable String getOffTheRecordSessionId() {
            return mOffTheRecordSessionId;
        }

        @Override
        public boolean isChild() {
            return false;
        }

        @Override
        public void wipe() {
            throw new UnsupportedOperationException(
                    "Profile data deletion requires a browser service");
        }
    }
}

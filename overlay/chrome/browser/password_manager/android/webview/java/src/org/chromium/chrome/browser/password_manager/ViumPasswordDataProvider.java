package org.chromium.chrome.browser.password_manager;

import org.jni_zero.CalledByNative;
import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.browsing_data.BrowsingDataBridge;
import org.chromium.chrome.browser.password_manager.PasswordStoreBridge.LocalHealthCounts;
import org.chromium.chrome.browser.password_manager.PasswordStoreBridge.LocalPasswordEntries;
import org.chromium.chrome.browser.password_manager.PasswordStoreBridge.LocalPasswordEntry;
import org.chromium.chrome.browser.password_manager.PasswordStoreBridge.LocalSiteCredentials;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.url.GURL;

import java.util.List;

@NullMarked
@ServiceImpl(BrowsingDataBridge.LocalPasswordDataProvider.class)
@JNINamespace("vium")
public final class ViumPasswordDataProvider implements BrowsingDataBridge.LocalPasswordDataProvider {
    private static boolean isRegularProfile(Profile profile) {
        return profile.isLocalProfile() && !profile.isOffTheRecord() && !profile.shutdownStarted();
    }

    private static String directory(Profile profile) {
        return ProfileManager.requireLocalOriginalProfileDirectory(profile).getAbsolutePath();
    }

    public static void listEntries(Profile profile, Callback<LocalPasswordEntries> callback) {
        if (!isRegularProfile(profile)) {
            callback.onResult(new LocalPasswordEntries(false, List.of()));
            return;
        }
        ViumPasswordDataProviderJni.get().listEntries(directory(profile), callback);
    }

    public static void readEntry(Profile profile, LocalPasswordEntry entry,
            Callback<@Nullable PasswordStoreCredential> callback) {
        if (!isRegularProfile(profile) || entry.blocked()) {
            callback.onResult(null);
            return;
        }
        ViumPasswordDataProviderJni.get().readEntry(directory(profile), entry.id(),
                entry.url(), entry.username(), callback);
    }

    public static void editEntry(Profile profile, LocalPasswordEntry entry,
            PasswordStoreCredential original, String username, String password,
            Callback<Boolean> callback) {
        if (!isRegularProfile(profile) || entry.blocked()) {
            callback.onResult(false);
            return;
        }
        ViumPasswordDataProviderJni.get().editEntry(directory(profile), entry.id(), entry.url(),
                entry.username(), original.getPassword(), username, password, callback);
    }

    public static void deleteEntry(Profile profile, LocalPasswordEntry entry, Callback<Boolean> callback) {
        if (!isRegularProfile(profile)) {
            callback.onResult(false);
            return;
        }
        ViumPasswordDataProviderJni.get().deleteEntry(directory(profile), entry.id(), entry.url(),
                entry.username(), entry.blocked(), callback);
    }

    @CalledByNative
    private static LocalPasswordEntry[] newMetadataEntries(int size) {
        return new LocalPasswordEntry[size];
    }

    @CalledByNative
    private static void insertMetadataEntry(LocalPasswordEntry[] entries, int index, int id,
            @JniType("GURL") GURL url, @JniType("std::u16string") String username, boolean blocked) {
        entries[index] = new LocalPasswordEntry(id, url, username, blocked);
    }

    @CalledByNative
    private static LocalPasswordEntries createMetadataEntries(boolean success, LocalPasswordEntry[] entries) {
        return new LocalPasswordEntries(success, List.of(entries));
    }

    public static String getSavePromptTitle(boolean update) {
        return ViumPasswordDataProviderJni.get().getSavePromptTitle(update);
    }

    public static String getNeverSaveLabel() {
        return ViumPasswordDataProviderJni.get().getNeverSaveLabel();
    }

    public static void querySite(Profile profile, String url, Callback<LocalSiteCredentials> callback) {
        if (!isRegularProfile(profile)) {
            callback.onResult(new LocalSiteCredentials(false, false, List.of()));
            return;
        }
        ViumPasswordDataProviderJni.get().querySite(
                directory(profile),
                new GURL(url), callback);
    }

    public static void saveSiteCredential(Profile profile, String url, String action,
            String username, String password, boolean update, String expectedPassword,
            Callback<Boolean> callback) {
        if (!isRegularProfile(profile)) {
            callback.onResult(false);
            return;
        }
        ViumPasswordDataProviderJni.get().saveSiteCredential(
                directory(profile),
                new GURL(url), new GURL(action), username, password, update, expectedPassword, callback);
    }

    public static void blockSite(Profile profile, String url, Callback<Boolean> callback) {
        if (!isRegularProfile(profile)) {
            callback.onResult(false);
            return;
        }
        ViumPasswordDataProviderJni.get().blockSite(
                directory(profile),
                new GURL(url), callback);
    }

    @CalledByNative
    private static PasswordStoreCredential[] newCredentials(int size) {
        return new PasswordStoreCredential[size];
    }

    @CalledByNative
    private static LocalSiteCredentials createSiteCredentials(boolean success, boolean blocked,
            PasswordStoreCredential[] credentials) {
        return new LocalSiteCredentials(success, blocked, List.of(credentials));
    }

    @Override
    public void clearPasswordData(
            Profile profile, long beginInclusiveMillis, long endExclusiveMillis,
            Callback<Boolean> onComplete) {
        ViumPasswordDataProviderJni.get().clearPasswordData(
                ProfileManager.requireLocalOriginalProfileDirectory(profile).getAbsolutePath(),
                beginInclusiveMillis, endExclusiveMillis, onComplete);
    }

    @Override
    public void getPasswordDataSummary(
            Profile profile, long beginInclusiveMillis, long endExclusiveMillis,
            Callback<String> onComplete) {
        ViumPasswordDataProviderJni.get().getPasswordDataSummary(
                ProfileManager.requireLocalOriginalProfileDirectory(profile).getAbsolutePath(),
                beginInclusiveMillis, endExclusiveMillis, onComplete);
    }

    @ServiceImpl(PasswordStoreBridge.LocalHealthProvider.class)
    public static final class HealthProvider implements PasswordStoreBridge.LocalHealthProvider {
        @Override
        public void check(Profile profile, Callback<LocalHealthCounts> callback) {
            ViumPasswordDataProviderJni.get().checkLocalPasswordHealth(
                    ProfileManager.requireLocalOriginalProfileDirectory(profile).getAbsolutePath(),
                    callback);
        }
    }

    @CalledByNative
    private static LocalHealthCounts createHealthCounts(int compromised, int weak, int reused) {
        return new LocalHealthCounts(compromised, weak, reused);
    }

    @NativeMethods
    interface Natives {
        void listEntries(@JniType("std::string") String directory,
                Callback<LocalPasswordEntries> callback);

        void readEntry(@JniType("std::string") String directory, int id,
                @JniType("GURL") GURL url, @JniType("std::u16string") String username,
                Callback<@Nullable PasswordStoreCredential> callback);

        void editEntry(@JniType("std::string") String directory, int id,
                @JniType("GURL") GURL url, @JniType("std::u16string") String oldUsername,
                @JniType("std::u16string") String oldPassword, @JniType("std::u16string") String username,
                @JniType("std::u16string") String password,
                @JniType("base::OnceCallback<void(bool)>") Callback<Boolean> callback);

        void deleteEntry(@JniType("std::string") String directory, int id,
                @JniType("GURL") GURL url, @JniType("std::u16string") String username, boolean blocked,
                @JniType("base::OnceCallback<void(bool)>") Callback<Boolean> callback);

        @JniType("std::u16string") String getSavePromptTitle(boolean update);

        @JniType("std::u16string") String getNeverSaveLabel();

        void querySite(@JniType("std::string") String directory, @JniType("GURL") GURL url,
                Callback<LocalSiteCredentials> callback);

        void saveSiteCredential(@JniType("std::string") String directory,
                @JniType("GURL") GURL url, @JniType("GURL") GURL action,
                @JniType("std::u16string") String username, @JniType("std::u16string") String password,
                boolean update, @JniType("std::u16string") String expectedPassword,
                @JniType("base::OnceCallback<void(bool)>") Callback<Boolean> callback);

        void blockSite(@JniType("std::string") String directory, @JniType("GURL") GURL url,
                @JniType("base::OnceCallback<void(bool)>") Callback<Boolean> callback);

        void checkLocalPasswordHealth(
                @JniType("std::string") String directory, Callback<LocalHealthCounts> callback);

        void clearPasswordData(
                @JniType("std::string") String directory, long beginInclusiveMillis,
                long endExclusiveMillis,
                @JniType("base::OnceCallback<void(bool)>") Callback<Boolean> onComplete);

        void getPasswordDataSummary(
                @JniType("std::string") String directory, long beginInclusiveMillis,
                long endExclusiveMillis,
                @JniType("base::OnceCallback<void(std::u16string)>") Callback<String> onComplete);
    }
}

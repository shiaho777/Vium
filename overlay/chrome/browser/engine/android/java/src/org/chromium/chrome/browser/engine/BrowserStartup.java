package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

@NullMarked
public interface BrowserStartup {
    interface Factory {
        BrowserStartup create();
    }

    @FunctionalInterface
    interface ProfilePageSessions {
        PageSessionFactory getFactory(@Nullable String regularId, @Nullable String offTheRecordId);
    }

    default @Nullable ProfilePageSessions getProfilePageSessions() {
        return null;
    }

    default PagePermissionSettings.@Nullable Store getSitePermissionStore(
            @Nullable String regularId, @Nullable String offTheRecordId) {
        return null;
    }

    default boolean usesNativeProfileManager() {
        return true;
    }

    default boolean usesAndroidViewCompositor() {
        return false;
    }

    default void setProfileNetworkRestrictions(boolean blockRegular, boolean blockPrivate) {}

    void prepareAsync(Executor executor, Consumer<@Nullable Exception> onComplete);

    default void warmUpRendererConnection() {}

    default void prepareProfilePreconnect(@Nullable String regularId) {}

    default boolean preconnect(@Nullable String regularId, String url) {
        return false;
    }

    default boolean prefetch(@Nullable String regularId, String url) {
        return false;
    }

    default void configureDeviceUserAgent() {}

    default void configureAfterPreInflation() {}

    default void configureBeforeStart() {}

    default void initializeWebSpeechRecognition() {}

    default void registerRendererCrashHandler(IntConsumer handler) {}

    default void startRendererBindingManagement() {}

    default void updateRendererProcessPriorityPolicy() {}

    default void startRemoteDebugging() {}

    default void clearSessionCookiesAfterDeviceReboot() {}

    default void recordBackupRestoreMetrics() {}

    default void flushPersistentProfileData() {}

    default void runAfterFlushingProfileData(Runnable onComplete) {
        flushPersistentProfileData();
        onComplete.run();
    }

    void startAsync(
            boolean startGpuProcess,
            boolean minimalBrowser,
            Runnable onSuccess,
            Consumer<@Nullable Exception> onFailure);

    void startSynchronously(boolean startGpuProcess);
}

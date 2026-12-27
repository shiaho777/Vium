package org.chromium.chrome.browser.init;

import android.os.StrictMode;

import org.chromium.base.CommandLine;
import org.chromium.base.ContextUtils;
import org.chromium.base.DeviceInfo;
import org.chromium.base.SysUtils;
import org.chromium.base.ThreadUtils;
import org.chromium.base.TraceEvent;
import org.chromium.base.library_loader.LibraryLoader;
import org.chromium.base.library_loader.LibraryProcessType;
import org.chromium.base.library_loader.ProcessInitException;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.DevToolsServer;
import org.chromium.chrome.browser.backup.ChromeBackupAgentImpl;
import org.chromium.chrome.browser.engine.BrowserStartup;
import org.chromium.chrome.browser.flags.ChromeFeatureList;
import org.chromium.chrome.browser.flags.ChromeSwitches;
import org.chromium.chrome.browser.prefs.LocalStatePrefs;
import org.chromium.chrome.browser.profiles.ProfileManagerUtils;
import org.chromium.components.crash.browser.ChildProcessCrashObserver;
import org.chromium.content_public.browser.BrowserStartupController;
import org.chromium.content_public.browser.BrowserStartupController.StartupMetrics;
import org.chromium.content_public.browser.ChildProcessLauncherHelper;
import org.chromium.content_public.browser.DeviceUtils;
import org.chromium.content_public.browser.SpeechRecognition;

import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

@NullMarked
public final class ChromiumBrowserStartup implements BrowserStartup {
    private @Nullable DevToolsServer mDevToolsServer;

    private ChromiumBrowserStartup() {}

    @ServiceImpl(BrowserStartup.Factory.class)
    public static final class Factory implements BrowserStartup.Factory {
        @Override
        public BrowserStartup create() {
            return new ChromiumBrowserStartup();
        }
    }

    @Override
    public void prepareAsync(Executor executor, Consumer<@Nullable Exception> onComplete) {
        executor.execute(
                () -> {
                    try {
                        LibraryLoader.getInstance().getMediator().ensureInitializedInMainProcess();
                        LibraryLoader.getInstance().ensureInitialized();
                    } catch (ProcessInitException failure) {
                        onComplete.accept(failure);
                        return;
                    }
                    onComplete.accept(null);
                });
    }

    @Override
    public void warmUpRendererConnection() {
        ChildProcessLauncherHelper.warmUpOnAnyThread(ContextUtils.getApplicationContext());
    }

    @Override
    public void configureDeviceUserAgent() {
        DeviceUtils.updateDeviceSpecificUserAgentSwitch(ContextUtils.getApplicationContext());
    }

    @Override
    public void configureAfterPreInflation() {
        if (SysUtils.isLowEndDevice()) {
            CommandLine.getInstance().appendSwitch(ChromeSwitches.DISABLE_DOMAIN_RELIABILITY);
        }
    }

    @Override
    public void configureBeforeStart() {
        InitializeFeatureList.setupBackgroundThreadPoolFieldTrial();
    }

    @Override
    public void initializeWebSpeechRecognition() {
        SpeechRecognition.initialize();
    }

    @Override
    public void registerRendererCrashHandler(IntConsumer handler) {
        ChildProcessCrashObserver.registerCrashCallback(handler::accept);
    }

    @Override
    public void startRendererBindingManagement() {
        ChildProcessLauncherHelper.initialize();
        boolean isProtectRecentlyVisibleTabEnabled =
                DeviceInfo.isDesktop() || ChromeFeatureList.sProtectRecentlyVisibleTab.isEnabled();
        if (SysUtils.isLowEndDevice() || isProtectRecentlyVisibleTabEnabled) return;
        ChildProcessLauncherHelper.startBindingManagement(ContextUtils.getApplicationContext());
    }

    @Override
    public void updateRendererProcessPriorityPolicy() {
        ChildProcessLauncherHelper.setIgnoreMainFrameVisibilityForImportance();
    }

    @Override
    public void startRemoteDebugging() {
        if (mDevToolsServer != null) return;
        mDevToolsServer = new DevToolsServer("chrome", LocalStatePrefs.get());
        mDevToolsServer.setRemoteDebuggingEnabled(
                true, DevToolsServer.Security.ALLOW_DEBUG_PERMISSION);
    }

    @Override
    public void clearSessionCookiesAfterDeviceReboot() {
        ProfileManagerUtils.removeSessionCookiesForAllProfiles();
    }

    @Override
    public void flushPersistentProfileData() {
        ProfileManagerUtils.flushPersistentDataForAllProfiles();
    }

    @Override
    public void recordBackupRestoreMetrics() {
        ChromeBackupAgentImpl.recordRestoreHistogram();
    }

    @Override
    public void startAsync(
            boolean startGpuProcess,
            boolean minimalBrowser,
            Runnable onSuccess,
            Consumer<@Nullable Exception> onFailure) {
        try {
            TraceEvent.begin("ChromeBrowserInitializer.startChromeBrowserProcessesAsync");
            BrowserStartupController.getInstance()
                    .startBrowserProcessesAsync(
                            LibraryProcessType.PROCESS_BROWSER,
                            startGpuProcess,
                            minimalBrowser,
                            false,
                            new BrowserStartupController.StartupCallback() {
                                @Override
                                public void onFailure() {
                                    onFailure.accept(null);
                                }

                                @Override
                                public void onSuccess(@Nullable StartupMetrics metrics) {
                                    onSuccess.run();
                                }
                            });
        } finally {
            TraceEvent.end("ChromeBrowserInitializer.startChromeBrowserProcessesAsync");
        }
    }

    @Override
    public void startSynchronously(boolean startGpuProcess) {
        try {
            TraceEvent.begin("ChromeBrowserInitializer.startChromeBrowserProcessesSync");
            ThreadUtils.assertOnUiThread();
            StrictMode.ThreadPolicy oldPolicy = StrictMode.allowThreadDiskReads();
            try {
                LibraryLoader.getInstance().ensureInitialized();
            } finally {
                StrictMode.setThreadPolicy(oldPolicy);
            }
            BrowserStartupController.getInstance()
                    .startBrowserProcessesSync(
                            LibraryProcessType.PROCESS_BROWSER, false, startGpuProcess);
        } finally {
            TraceEvent.end("ChromeBrowserInitializer.startChromeBrowserProcessesSync");
        }
    }
}

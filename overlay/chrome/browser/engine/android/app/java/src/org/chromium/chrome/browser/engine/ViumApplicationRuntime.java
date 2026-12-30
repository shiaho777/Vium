package org.chromium.chrome.browser.engine;

import android.content.Context;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.Callback;
import org.chromium.base.ContextUtils;
import org.chromium.base.LocaleUtils;
import org.chromium.base.StrictModeContext;
import org.chromium.base.ThreadUtils;
import org.chromium.base.library_loader.LibraryLoader;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.browsing_data.LocalBrowsingData;
import org.chromium.chrome.browser.engine.webview.EngineData;
import org.chromium.chrome.browser.engine.webview.WebViewBrowserStartup;
import org.chromium.chrome.browser.engine.webview.WebViewProfileSessions;
import org.chromium.chrome.browser.history.ViumProfileHistory;
import org.chromium.chrome.browser.search_engines.ViumProfileSearchServices;
import org.chromium.chrome.browser.share.LocalShareTargetsStore;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

@JNINamespace("vium")
@NullMarked
public final class ViumApplicationRuntime {
    private ViumApplicationRuntime() {}

    @ServiceImpl(BrowserStartup.Factory.class)
    public static final class Factory implements BrowserStartup.Factory {
        @Override
        public BrowserStartup create() {
            return createBrowserStartup(
                    ContextUtils.getApplicationContext(),
                    PostTask.getTaskRunner(TaskTraits.USER_VISIBLE_MAY_BLOCK));
        }
    }

    public static BrowserStartup createBrowserStartup(Context context, Executor startupExecutor) {
        Context applicationContext = context.getApplicationContext();
        var siteData =
                new LocalBrowsingData.Provider() {
                    @Override
                    public boolean supportsSiteDataDeletion() {
                        return WebViewProfileSessions.supportsSiteDataDeletion();
                    }

                    @Override
                    public void getSiteData(@Nullable String profileId,
                            @Nullable String offTheRecordId,
                            Callback<List<LocalBrowsingData.SiteData>> callback) {
                        WebViewProfileSessions.getSiteData(applicationContext, profileId,
                                offTheRecordId, entries -> {
                                    var result = new ArrayList<LocalBrowsingData.SiteData>();
                                    for (var entry : entries) {
                                        result.add(new LocalBrowsingData.SiteData(
                                                entry.origin(), entry.knownStorageBytes()));
                                    }
                                    callback.onResult(result);
                                });
                    }

                    @Override
                    public boolean clearSiteData(@Nullable String profileId,
                            @Nullable String offTheRecordId, String host, Runnable onComplete) {
                        if (offTheRecordId == null) {
                            return EngineData.clearBrowsingData(applicationContext,profileId,true,false,host,
                                    (ok,ignored) -> {
                                        if (!ok) {
                                            int message = applicationContext.getResources().getIdentifier(
                                                    "vium_clear_failed","string",applicationContext.getPackageName());
                                            if (message != 0) android.widget.Toast.makeText(
                                                    applicationContext,message,android.widget.Toast.LENGTH_LONG).show();
                                        }
                                        onComplete.run();
                                    });
                        }
                        return WebViewProfileSessions.clearSiteData(applicationContext,
                                profileId, offTheRecordId, host, onComplete);
                    }

                    @Override
                    public boolean clearProfileData(
                            @Nullable String profileId, @Nullable String offTheRecordId,
                            boolean siteData, boolean cache, java.util.function.BiConsumer<Boolean, Boolean> onComplete) {
                        if (offTheRecordId == null) {
                            return EngineData.clearBrowsingData(applicationContext,profileId,siteData,cache,null,onComplete);
                        }
                        return WebViewProfileSessions.clearProfileData(applicationContext, profileId,
                                offTheRecordId, siteData, cache, () -> onComplete.accept(true,true));
                    }

                    @Override
                    public void clearSiteSettings(
                            @Nullable String profileId,
                            @Nullable String offTheRecordId,
                            long beginInclusiveMillis,
                            long endExclusiveMillis) {
                        WebViewProfileSessions.clearSiteSettings(
                                applicationContext,
                                profileId,
                                offTheRecordId,
                                beginInclusiveMillis,
                                endExclusiveMillis);
                    }

                    @Override
                    public String getSiteSettingsSummary(
                            @Nullable String profileId,
                            long beginInclusiveMillis,
                            long endExclusiveMillis) {
                        int siteCount =
                                WebViewProfileSessions.countSiteSettings(
                                        applicationContext,
                                        profileId,
                                        null,
                                        beginInclusiveMillis,
                                        endExclusiveMillis);
                        return ViumApplicationRuntimeJni.get().formatSiteSettingsSummary(siteCount);
                    }

                    @Override
                    public String formatTabsSummary(int tabCount, int windowCount) {
                        return ViumApplicationRuntimeJni.get()
                                .formatTabsSummary(tabCount, windowCount);
                    }

                    @Override
                    public void clearShareHistory(String profileName, long beginMillis,
                            long endMillis, Callback<Boolean> onComplete) {
                        LocalShareTargetsStore.clear(profileName, beginMillis, endMillis, onComplete);
                    }
                };
        return new WebViewBrowserStartup(
                applicationContext, startupExecutor, () -> initializeOnUiThread(siteData));
    }

    private static void initializeOnUiThread(LocalBrowsingData.Provider siteData) {
        ThreadUtils.checkUiThread();
        LibraryLoader.getInstance().ensureInitialized();
        try (StrictModeContext ignored = StrictModeContext.allowDiskReads()) {
            ViumApplicationRuntimeJni.get()
                    .initializeApplication(LocaleUtils.getDefaultLocaleString());
        }
        ViumProfileSearchServices.install();
        ViumProfileHistory.install();
        LocalBrowsingData.install(siteData);
    }

    @NativeMethods
    interface Natives {
        void initializeApplication(@JniType("std::string") String locale);

        @JniType("std::u16string")
        String formatSiteSettingsSummary(int siteCount);

        @JniType("std::u16string")
        String formatTabsSummary(int tabCount, int windowCount);
    }
}

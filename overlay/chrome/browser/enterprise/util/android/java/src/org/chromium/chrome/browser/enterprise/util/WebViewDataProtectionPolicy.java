package org.chromium.chrome.browser.enterprise.util;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabNavigation;
import org.chromium.chrome.browser.tab.TabObserver;
import org.chromium.url.GURL;

import java.util.Map;
import java.util.WeakHashMap;

@NullMarked
@JNINamespace("vium")
@ServiceImpl(DataProtectionBridge.LocalPolicy.class)
public final class WebViewDataProtectionPolicy implements DataProtectionBridge.LocalPolicy {
    private final Map<Tab, TabObserver> mScreenshotObservers = new WeakHashMap<>();

    @Override
    public boolean hasBlockingScreenshotRule(Profile profile) {
        return WebViewDataProtectionPolicyJni.get().hasBlockingScreenshotRule(directory(profile));
    }

    @Override
    public boolean isScreenshotAllowed(Tab tab) {
        return isScreenshotAllowed(tab, tab.getUrl());
    }

    private boolean isScreenshotAllowed(Tab tab, GURL url) {
        Profile profile = tab.getProfile();
        return !hasRealtimeUrlCheckPolicy()
                && !WebViewDataProtectionPolicyJni.get().blockScreenshots(
                        directory(profile), url.getSpec(), profile.isOffTheRecord());
    }

    @Override
    public void registerScreenshotSubscriptionCallback(Tab tab, Callback<Boolean> callback) {
        clearScreenshotSubscriptionCallback(tab);
        TabObserver observer = new TabObserver() {
            @Override
            public void onPrimaryNavigationStarted(Tab tab, TabNavigation navigation) {
                if (navigation.inPrimaryMainFrame()) {
                    callback.onResult(isScreenshotAllowed(tab)
                            && isScreenshotAllowed(tab, navigation.url()));
                }
            }

            @Override
            public void onPrimaryNavigationFinished(Tab tab, TabNavigation navigation) {
                if (navigation.inPrimaryMainFrame()
                        && (!navigation.committed() || navigation.sameDocument())) {
                    callback.onResult(isScreenshotAllowed(tab));
                }
            }

            @Override
            public void onPageLoadFinished(Tab tab, GURL url) {
                callback.onResult(isScreenshotAllowed(tab, url));
            }

            @Override
            public void onPageLoadFailed(Tab tab, int errorCode) {
                callback.onResult(isScreenshotAllowed(tab));
            }

            @Override
            public void onDestroyed(Tab tab) {
                clearScreenshotSubscriptionCallback(tab);
            }
        };
        mScreenshotObservers.put(tab, observer);
        tab.addObserver(observer);
    }

    @Override
    public void clearScreenshotSubscriptionCallback(Tab tab) {
        var observer = mScreenshotObservers.remove(tab);
        if (observer != null) tab.removeObserver(observer);
    }

    @Override
    public boolean hasRealtimeUrlCheckPolicy() {
        return WebViewDataProtectionPolicyJni.get().hasRealtimeUrlCheckPolicy();
    }

    @Override
    public boolean canSearchWithoutPageContext() {
        return !WebViewDataProtectionPolicyJni.get().hasDataControlsRules();
    }

    private static String directory(Profile profile) {
        return ProfileManager.requireLocalOriginalProfileDirectory(profile).getAbsolutePath();
    }

    @NativeMethods
    interface Natives {
        boolean hasBlockingScreenshotRule(@JniType("std::string") String directory);

        boolean blockScreenshots(
                @JniType("std::string") String directory,
                @JniType("std::string") String url,
                boolean incognito);

        boolean hasRealtimeUrlCheckPolicy();

        boolean hasDataControlsRules();
    }
}

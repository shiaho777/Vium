package org.chromium.chrome.browser.site_settings;

import org.jni_zero.CalledByNative;
import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.lifetime.Destroyable;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileKeyedMap;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.components.browser_ui.site_settings.ContentSettingException;
import org.chromium.components.browser_ui.site_settings.WebsitePreferenceBridge.LocalPermissionOrigin;
import org.chromium.components.browser_ui.site_settings.WebsitePreferenceBridge.LocalPermissionStore;
import org.chromium.components.content_settings.ContentSetting;
import org.chromium.components.content_settings.ContentSettingSource;
import org.chromium.components.content_settings.ContentSettingsObserver;
import org.chromium.components.content_settings.ContentSettingsType;
import org.chromium.components.content_settings.ProviderType;
import org.chromium.url.GURL;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@NullMarked
@JNINamespace("vium")
@ServiceImpl(ChromeSiteSettingsDelegate.LocalContentSettingsBindings.class)
public final class WebViewContentSettingsBindings
        implements ChromeSiteSettingsDelegate.LocalContentSettingsBindings {
    private final ProfileKeyedMap<SettingsMap> mMaps = ProfileKeyedMap.createMapOfDestroyables();

    @Override
    public LocalPermissionStore getForProfile(
            Profile profile, @ContentSettingsType.EnumType int type) {
        return mMaps.getForProfile(profile, SettingsMap::new).getStore(type);
    }

    @Override
    public Runnable observeContentSettings(Profile profile, ContentSettingsObserver observer) {
        return mMaps.getForProfile(profile, SettingsMap::new).observe(observer);
    }

    @Override
    public ChromeSiteSettingsDelegate.ThirdPartyCookieRule getThirdPartyCookieRule(Profile profile, GURL url) {
        if (!url.isValid()) {
            return new ChromeSiteSettingsDelegate.ThirdPartyCookieRule(ContentSetting.DEFAULT, ContentSettingSource.NONE);
        }
        int[] rule = WebViewContentSettingsBindingsJni.get().getThirdPartyCookieRule(
                mMaps.getForProfile(profile, SettingsMap::new).getNativeMap(), url.getSpec());
        return new ChromeSiteSettingsDelegate.ThirdPartyCookieRule(rule[0], rule[1]);
    }

    @Override
    public void setThirdPartyCookieRule(Profile profile, GURL url, @ContentSetting int setting) {
        WebViewContentSettingsBindingsJni.get().setThirdPartyCookieRule(
                mMaps.getForProfile(profile, SettingsMap::new).getNativeMap(), url.getSpec(), setting);
    }

    @Override
    public boolean isPatternValid(String pattern) {
        return WebViewContentSettingsBindingsJni.get().isPatternValid(pattern);
    }

    @Override
    public boolean urlMatchesPattern(String url, String pattern) {
        return WebViewContentSettingsBindingsJni.get().urlMatchesPattern(url, pattern);
    }

    @Override
    public int getSettingSource(int provider) {
        return WebViewContentSettingsBindingsJni.get().getSettingSource(provider);
    }

    @Override
    public void recordContentSettingsHistogram(String histogram, int type) {
        WebViewContentSettingsBindingsJni.get().recordContentSettingsHistogram(histogram, type);
    }

    @Override
    public String convertPattern(String pattern, boolean includeSubdomains) {
        return WebViewContentSettingsBindingsJni.get().convertPattern(pattern, includeSubdomains);
    }

    @Override
    public void clearSiteSettings(Profile profile, long beginInclusiveMillis, long endExclusiveMillis) {
        if (profile.shutdownStarted()) return;
        var map = mMaps.getForProfile(profile, SettingsMap::new);
        WebViewContentSettingsBindingsJni.get().clearExceptions(
                map.getNativeMap(), beginInclusiveMillis, endExclusiveMillis);
    }

    @CalledByNative
    private static void addException(
            ArrayList<ContentSettingException> exceptions,
            @ContentSettingsType.EnumType int type,
            @JniType("std::string") String primary,
            @JniType("std::string") String secondary,
            @ContentSetting int setting,
            @ProviderType.EnumType int source) {
        exceptions.add(
                new ContentSettingException(type, primary, secondary, setting, source, null, false));
    }

    private static final class SettingsMap implements Destroyable {
        private final Map<Integer, Store> mStores = new HashMap<>();
        private final Set<Long> mObservers = new HashSet<>();
        private long mNativeMap;

        SettingsMap(Profile profile) {
            mNativeMap = WebViewContentSettingsBindingsJni.get().create(
                    ProfileManager.requireLocalOriginalProfileDirectory(profile).getAbsolutePath(),
                    profile.isOffTheRecord());
        }

        private long getNativeMap() {
            if (mNativeMap == 0) throw new IllegalStateException("Content settings were destroyed");
            return mNativeMap;
        }

        LocalPermissionStore getStore(@ContentSettingsType.EnumType int type) {
            return mStores.computeIfAbsent(type, key -> new Store(this, key));
        }

        Runnable observe(ContentSettingsObserver observer) {
            long handle = WebViewContentSettingsBindingsJni.get().createObserver(getNativeMap(), observer);
            mObservers.add(handle);
            return () -> {
                if (mObservers.remove(handle)) WebViewContentSettingsBindingsJni.get().destroyObserver(handle);
            };
        }

        @Override
        public void destroy() {
            long nativeMap = mNativeMap;
            mNativeMap = 0;
            mStores.clear();
            for (long handle : mObservers) WebViewContentSettingsBindingsJni.get().destroyObserver(handle);
            mObservers.clear();
            if (nativeMap != 0) WebViewContentSettingsBindingsJni.get().destroy(nativeMap);
        }
    }

    @CalledByNative
    private static void notifyContentSettingChanged(ContentSettingsObserver observer,
            @JniType("std::string") String primary, @JniType("std::string") String secondary,
            @ContentSettingsType.EnumType int type) {
        observer.notifyLocalContentSettingChanged(primary, secondary, type);
    }

    private static final class Store implements LocalPermissionStore {
        private final SettingsMap mMap;
        private final @ContentSettingsType.EnumType int mType;

        Store(SettingsMap map, @ContentSettingsType.EnumType int type) {
            mMap = map;
            mType = type;
        }

        @Override
        public List<LocalPermissionOrigin> getOrigins() {
            var origins = new ArrayList<LocalPermissionOrigin>();
            for (var exception : getContentSettingExceptions()) {
                String secondary = exception.getSecondaryPattern();
                origins.add(new LocalPermissionOrigin(
                        exception.getPrimaryPattern(), secondary == null ? "*" : secondary));
            }
            return origins;
        }

        @Override
        public List<ContentSettingException> getContentSettingExceptions() {
            var exceptions = new ArrayList<ContentSettingException>();
            WebViewContentSettingsBindingsJni.get()
                    .getExceptions(mMap.getNativeMap(), mType, exceptions);
            return exceptions;
        }

        @Override
        public int getException(String requesting, String embedding) {
            return WebViewContentSettingsBindingsJni.get().getException(
                    mMap.getNativeMap(), mType, requesting, embedding);
        }

        @Override
        public void setException(String requesting, String embedding, int value) {
            WebViewContentSettingsBindingsJni.get().setException(
                    mMap.getNativeMap(), mType, requesting, embedding, value, false);
        }

        @Override
        public void setCustomScopeException(String requesting, String embedding, int value) {
            WebViewContentSettingsBindingsJni.get().setException(
                    mMap.getNativeMap(), mType, requesting, embedding, value, true);
        }

        @Override
        public boolean isEnabled() {
            return getDefaultSetting() == ContentSetting.ALLOW;
        }

        @Override
        public void setEnabled(boolean enabled) {
            setDefaultSetting(enabled ? ContentSetting.ALLOW : ContentSetting.BLOCK);
        }

        @Override
        public int getDefaultSetting() {
            return WebViewContentSettingsBindingsJni.get()
                    .getDefaultSetting(mMap.getNativeMap(), mType);
        }

        @Override
        public int getDefaultSettingSource() {
            return WebViewContentSettingsBindingsJni.get()
                    .getDefaultSettingSource(mMap.getNativeMap(), mType);
        }

        @Override
        public void setDefaultSetting(int setting) {
            WebViewContentSettingsBindingsJni.get()
                    .setDefaultSetting(mMap.getNativeMap(), mType, setting);
        }

        @Override
        public boolean isPatternValid(String pattern) {
            return WebViewContentSettingsBindingsJni.get().isPatternValid(pattern);
        }
    }

    @NativeMethods
    interface Natives {
        long create(@JniType("std::string") String profilePath, boolean offTheRecord);

        void destroy(long mapHandle);

        long createObserver(long mapHandle, ContentSettingsObserver observer);

        void destroyObserver(long observerHandle);

        @JniType("std::vector<int32_t>")
        int[] getThirdPartyCookieRule(long mapHandle, @JniType("std::string") String url);

        void setThirdPartyCookieRule(long mapHandle, @JniType("std::string") String url,
                @ContentSetting int setting);

        void getExceptions(
                long mapHandle,
                @JniType("ContentSettingsType") int type,
                ArrayList<ContentSettingException> exceptions);

        int getException(
                long mapHandle,
                @JniType("ContentSettingsType") int type,
                @JniType("std::string") String requesting,
                @JniType("std::string") String embedding);

        void setException(
                long mapHandle,
                @JniType("ContentSettingsType") int type,
                @JniType("std::string") String requesting,
                @JniType("std::string") String embedding,
                int value,
                boolean customScope);

        int getDefaultSetting(long mapHandle, @JniType("ContentSettingsType") int type);

        int getDefaultSettingSource(long mapHandle, @JniType("ContentSettingsType") int type);

        void setDefaultSetting(long mapHandle, @JniType("ContentSettingsType") int type, int value);

        void clearExceptions(long mapHandle, long beginInclusiveMillis, long endExclusiveMillis);

        boolean isPatternValid(@JniType("std::string") String pattern);

        boolean urlMatchesPattern(@JniType("std::string") String url,
                @JniType("std::string") String pattern);

        int getSettingSource(int provider);

        void recordContentSettingsHistogram(@JniType("std::string") String histogram,
                @JniType("ContentSettingsType") int type);

        @JniType("std::string")
        String convertPattern(@JniType("std::string") String pattern, boolean includeSubdomains);
    }
}

package org.chromium.chrome.browser.locale;

import org.jni_zero.JniPtr;
import org.jni_zero.JniType;
import org.jni_zero.JniTypeToken;
import org.jni_zero.JniUniquePtr;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;

@NullMarked
public class LocaleTemplateUrlLoader {
    @JniType("::LocaleTemplateUrlLoader")
    interface NativeLocaleTemplateUrlLoader extends JniTypeToken {}

    private final JniUniquePtr<NativeLocaleTemplateUrlLoader> mNativeLocaleTemplateUrlLoader;
    private boolean mAddedToService;

    @Deprecated
    public LocaleTemplateUrlLoader(String localeId) {
        this(localeId, ProfileManager.getLastUsedRegularProfile());
    }

    public LocaleTemplateUrlLoader(String localeId, Profile profile) {
        assert localeId.length() == 2;
        var directory = ProfileManager.requireLocalOriginalProfileDirectory(profile);
        mNativeLocaleTemplateUrlLoader =
                LocaleTemplateUrlLoaderJni.get().init(localeId, directory.getAbsolutePath());
    }

    public void destroy() {
        mNativeLocaleTemplateUrlLoader.destroy();
    }

    public boolean loadTemplateUrls() {
        mAddedToService =
                LocaleTemplateUrlLoaderJni.get().loadTemplateUrls(mNativeLocaleTemplateUrlLoader);
        return mAddedToService;
    }

    public void removeTemplateUrls() {
        if (mAddedToService) {
            LocaleTemplateUrlLoaderJni.get().removeTemplateUrls(mNativeLocaleTemplateUrlLoader);
        }
    }

    public void overrideDefaultSearchProvider() {
        LocaleTemplateUrlLoaderJni.get()
                .overrideDefaultSearchProvider(mNativeLocaleTemplateUrlLoader);
    }

    public void setGoogleAsDefaultSearch() {
        LocaleTemplateUrlLoaderJni.get().setGoogleAsDefaultSearch(mNativeLocaleTemplateUrlLoader);
    }

    @NativeMethods
    interface Natives {
        JniUniquePtr<NativeLocaleTemplateUrlLoader> init(
                @JniType("std::string") String localeId,
                @JniType("std::string") String profileDirectory);

        boolean loadTemplateUrls(JniPtr<NativeLocaleTemplateUrlLoader> self);

        void removeTemplateUrls(JniPtr<NativeLocaleTemplateUrlLoader> self);

        void overrideDefaultSearchProvider(JniPtr<NativeLocaleTemplateUrlLoader> self);

        void setGoogleAsDefaultSearch(JniPtr<NativeLocaleTemplateUrlLoader> self);
    }
}

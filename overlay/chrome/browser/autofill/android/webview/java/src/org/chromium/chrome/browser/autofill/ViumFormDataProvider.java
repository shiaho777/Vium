package org.chromium.chrome.browser.autofill;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.Callback;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.browsing_data.BrowsingDataBridge;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;

@NullMarked
@ServiceImpl(BrowsingDataBridge.LocalFormDataProvider.class)
@JNINamespace("vium")
public final class ViumFormDataProvider implements BrowsingDataBridge.LocalFormDataProvider {
    @Override
    public void clearFormData(
            Profile profile,
            long beginInclusiveMillis,
            long endExclusiveMillis,
            Callback<Boolean> onComplete) {
        ViumFormDataProviderJni.get()
                .clearFormData(
                        ProfileManager.requireLocalOriginalProfileDirectory(profile)
                                .getAbsolutePath(),
                        AutofillImageFetcherFactory.getForProfile(profile),
                        beginInclusiveMillis,
                        endExclusiveMillis,
                        onComplete);
    }

    @Override
    public void getFormDataSummary(
            Profile profile,
            long beginInclusiveMillis,
            long endExclusiveMillis,
            Callback<String> onComplete) {
        ViumFormDataProviderJni.get()
                .getFormDataSummary(
                        ProfileManager.requireLocalOriginalProfileDirectory(profile)
                                .getAbsolutePath(),
                        AutofillImageFetcherFactory.getForProfile(profile),
                        beginInclusiveMillis,
                        endExclusiveMillis,
                        onComplete);
    }

    @NativeMethods
    interface Natives {
        void getFormDataSummary(
                @JniType("std::string") String profileDirectory,
                AutofillImageFetcher imageFetcher,
                long beginInclusiveMillis,
                long endExclusiveMillis,
                @JniType("base::OnceCallback<void(std::u16string)>") Callback<String> onComplete);


        void clearFormData(
                @JniType("std::string") String profileDirectory,
                AutofillImageFetcher imageFetcher,
                long beginInclusiveMillis,
                long endExclusiveMillis,
                @JniType("base::OnceCallback<void(bool)>") Callback<Boolean> onComplete);
    }
}

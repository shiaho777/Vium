package org.chromium.chrome.browser.profiles;

import org.chromium.build.annotations.NullMarked;
import org.jni_zero.CalledByNative;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import java.util.List;

@NullMarked
final class ChromiumProfileAttributesStorage extends ProfileAttributesStorage {
    @CalledByNative
    private static ChromiumProfileAttributesStorage create() {
        var storage = new ChromiumProfileAttributesStorage();
        setChromiumStorage(storage);
        return storage;
    }

    @CalledByNative
    private void destroy() {
        setChromiumStorage(null);
    }

    @Override
    List<ProfileAttributesEntry> getAllProfilesAttributes() {
        return ChromiumProfileAttributesStorageJni.get().getAllProfilesAttributes();
    }

    @NativeMethods
    interface Natives {
        @JniType("std::vector<jni_zero::ScopedJavaLocalRef<jobject>>")
        List<ProfileAttributesEntry> getAllProfilesAttributes();
    }
}

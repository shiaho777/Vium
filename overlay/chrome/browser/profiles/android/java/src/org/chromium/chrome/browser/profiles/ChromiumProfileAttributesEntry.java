package org.chromium.chrome.browser.profiles;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.google_apis.gaia.GaiaId;
import org.jni_zero.CalledByNative;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

@NullMarked
final class ChromiumProfileAttributesEntry extends ProfileAttributesEntry {
    @CalledByNative
    ChromiumProfileAttributesEntry(@JniType("std::string") String profilePath) {
        super(profilePath);
    }

    @Override
    @Nullable
    GaiaId getGaiaId() {
        return ChromiumProfileAttributesEntryJni.get().getGaiaId(getPath());
    }

    @Override
    boolean isOmitted() {
        return ChromiumProfileAttributesEntryJni.get().isOmitted(getPath());
    }

    @NativeMethods
    interface Natives {
        @JniType("std::optional<GaiaId>")
        @Nullable
        GaiaId getGaiaId(@JniType("std::string") String profilePath);

        boolean isOmitted(@JniType("std::string") String profilePath);
    }
}

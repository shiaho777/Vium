package org.chromium.chrome.browser.profiles;

import org.chromium.build.annotations.NullMarked;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

@NullMarked
final class OtrProfileIdFactory {
    private OtrProfileIdFactory() {}

    static OtrProfileId createUnique(String prefix) {
        if (ProfileManager.isUsingLocalProfiles()) return OtrProfileId.createLocalId(prefix);
        return OtrProfileIdFactoryJni.get().createUniqueOtrProfileId(prefix);
    }

    static OtrProfileId createUniqueIncognitoCctId() {
        if (ProfileManager.isUsingLocalProfiles()) return OtrProfileId.createLocalIncognitoCctId();
        return OtrProfileIdFactoryJni.get().createUniqueIncognitoCctId();
    }

    @NativeMethods
    interface Natives {
        OtrProfileId createUniqueOtrProfileId(@JniType("std::string") String prefix);

        OtrProfileId createUniqueIncognitoCctId();
    }
}

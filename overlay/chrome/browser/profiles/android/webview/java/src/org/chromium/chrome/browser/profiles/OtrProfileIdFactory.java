package org.chromium.chrome.browser.profiles;

import org.chromium.build.annotations.NullMarked;

@NullMarked
final class OtrProfileIdFactory {
    private OtrProfileIdFactory() {}

    static OtrProfileId createUnique(String prefix) {
        return OtrProfileId.createLocalId(prefix);
    }

    static OtrProfileId createUniqueIncognitoCctId() {
        return OtrProfileId.createLocalIncognitoCctId();
    }
}

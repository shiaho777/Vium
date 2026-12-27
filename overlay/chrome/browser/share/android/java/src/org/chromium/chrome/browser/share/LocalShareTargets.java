package org.chromium.chrome.browser.share;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;

import java.util.List;

@NullMarked
@ServiceImpl(ShareTargets.class)
public final class LocalShareTargets implements ShareTargets {
    @Override
    public void add(Profile profile, String target) {
        if (!profile.isOffTheRecord()) LocalShareTargetsStore.add(profile.getBaseName(), target);
    }

    @Override
    public void clear(Profile profile) {
        if (!profile.isOffTheRecord()) {
            LocalShareTargetsStore.clear(profile.getBaseName(), Long.MIN_VALUE, Long.MAX_VALUE,
                    ignored -> {});
        }
    }

    @Override
    public void rank(Profile profile, String type, List<String> available, int fold, int length,
            boolean persist, Callback<List<String>> callback) {
        LocalShareTargetsStore.rank(profile.getOriginalProfile().getBaseName(), type, available,
                fold, length, persist && !profile.isOffTheRecord(), callback);
    }
}

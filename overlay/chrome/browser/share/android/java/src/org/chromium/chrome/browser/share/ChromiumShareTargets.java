package org.chromium.chrome.browser.share;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;

import java.util.Arrays;
import java.util.List;

@NullMarked
@ServiceImpl(ShareTargets.class)
public final class ChromiumShareTargets implements ShareTargets {
    @Override
    public void add(Profile profile, String target) {
        ShareHistoryBridgeJni.get().addShareEntry(profile, target);
    }

    @Override
    public void clear(Profile profile) {
        ShareHistoryBridgeJni.get().clear(profile);
    }

    @Override
    public void rank(Profile profile, String type, List<String> available, int fold, int length,
            boolean persist, Callback<List<String>> callback) {
        ShareRankingBridgeJni.get().rank(profile, type, available, fold, length, persist,
                result -> callback.onResult(Arrays.asList(result)));
    }
}

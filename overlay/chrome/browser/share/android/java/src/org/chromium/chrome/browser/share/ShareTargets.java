package org.chromium.chrome.browser.share;

import org.chromium.base.Callback;
import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;

import java.util.List;

@NullMarked
public interface ShareTargets {
    void add(Profile profile, String target);

    void clear(Profile profile);

    void rank(Profile profile, String type, List<String> available, int fold, int length,
            boolean persist, Callback<List<String>> callback);

    final class Holder {
        private static final ShareTargets INSTANCE;

        static {
            @Nullable ShareTargets provider = ServiceLoaderUtil.maybeCreate(ShareTargets.class);
            if (provider == null) throw new IllegalStateException("Share target provider is missing");
            INSTANCE = provider;
        }

        private Holder() {}
    }

    static ShareTargets get() {
        return Holder.INSTANCE;
    }
}

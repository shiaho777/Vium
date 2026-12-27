package org.chromium.chrome.browser.feedback;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;

import java.util.List;

@NullMarked
public interface EngineFeedbackSources {
    void addSystemSources(List<AsyncFeedbackSource> sources);

    AsyncFeedbackSource createFamilySource(Profile profile);

    final class Holder {
        private static final @Nullable EngineFeedbackSources INSTANCE =
                ServiceLoaderUtil.maybeCreate(EngineFeedbackSources.class);

        private Holder() {}
    }

    static void addDiagnostics(List<AsyncFeedbackSource> sources) {
        EngineFeedbackSources engine = Holder.INSTANCE;
        if (engine == null) {
            sources.add(new AndroidSystemFeedbackSource());
        } else {
            engine.addSystemSources(sources);
        }
    }

    static void addFamilyDiagnostics(List<AsyncFeedbackSource> sources, Profile profile) {
        EngineFeedbackSources engine = Holder.INSTANCE;
        if (engine != null && !profile.isOffTheRecord()) {
            sources.add(engine.createFamilySource(profile));
        }
    }
}

package org.chromium.chrome.browser.feedback;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;

import java.util.List;

@NullMarked
@ServiceImpl(EngineFeedbackSources.class)
public final class ChromiumFeedbackSources implements EngineFeedbackSources {
    @Override
    public void addSystemSources(List<AsyncFeedbackSource> sources) {
        sources.add(new SystemInfoFeedbackSource());
        sources.add(new ProcessIdFeedbackSource());
    }

    @Override
    public AsyncFeedbackSource createFamilySource(Profile profile) {
        return new FamilyInfoFeedbackSource(profile);
    }
}

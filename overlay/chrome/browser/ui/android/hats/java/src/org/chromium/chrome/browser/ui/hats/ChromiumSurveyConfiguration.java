package org.chromium.chrome.browser.ui.hats;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(SurveyConfig.NativeBindings.class)
public final class ChromiumSurveyConfiguration implements SurveyConfig.NativeBindings {
    @Override
    public SurveyConfig.Natives get() {
        return SurveyConfigJni.get();
    }
}

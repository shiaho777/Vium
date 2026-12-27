package org.chromium.chrome.browser.ui;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ExclusiveAccessNativeBindings.class)
public final class ChromiumExclusiveAccessBindings implements ExclusiveAccessNativeBindings {
    @Override
    public ExclusiveAccessManager.Natives manager() {
        return ExclusiveAccessManagerJni.get();
    }

    @Override
    public ExclusiveAccessContext.Natives context() {
        return ExclusiveAccessContextJni.get();
    }
}

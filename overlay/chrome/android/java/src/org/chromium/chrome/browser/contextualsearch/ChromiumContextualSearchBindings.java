package org.chromium.chrome.browser.contextualsearch;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ContextualSearchManager.NativeBindings.class)
public final class ChromiumContextualSearchBindings
        implements ContextualSearchManager.NativeBindings {
    @Override
    public ContextualSearchManager.Natives get() {
        return ContextualSearchManagerJni.get();
    }
}

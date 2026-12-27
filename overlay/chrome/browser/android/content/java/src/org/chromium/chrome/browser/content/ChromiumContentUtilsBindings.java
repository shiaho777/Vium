package org.chromium.chrome.browser.content;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ContentUtils.ChromiumBindings.class)
public final class ChromiumContentUtilsBindings implements ContentUtils.ChromiumBindings {
    @Override
    public ContentUtils.Natives get() {
        return ContentUtilsJni.get();
    }
}

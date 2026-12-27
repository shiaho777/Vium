package org.chromium.chrome.browser.omnibox;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(OmniboxPrerender.Factory.class)
public final class ChromiumOmniboxPrerenderFactory implements OmniboxPrerender.Factory {
    @Override
    public OmniboxPrerender create() {
        return new OmniboxPrerender(OmniboxPrerenderJni.get());
    }
}

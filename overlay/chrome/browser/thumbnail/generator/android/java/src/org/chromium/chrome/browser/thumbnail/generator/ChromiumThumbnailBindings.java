package org.chromium.chrome.browser.thumbnail.generator;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ThumbnailGenerator.ChromiumBindings.class)
public final class ChromiumThumbnailBindings implements ThumbnailGenerator.ChromiumBindings {
    @Override
    public ThumbnailGenerator.Natives get() {
        return ThumbnailGeneratorJni.get();
    }
}

package org.chromium.chrome.browser.tab;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.SavedPageState;
import org.chromium.chrome.browser.engine.SavedPageStateCodec;

import java.nio.ByteBuffer;

@NullMarked
public final class ChromiumSavedPageStateCodec implements SavedPageStateCodec {
    @Override
    public int getFormat(SavedPageState state) {
        if (!(state instanceof WebContentsState)) {
            throw new IllegalArgumentException("Expected Chromium page state");
        }
        return CHROMIUM_FORMAT;
    }

    @Override
    public @Nullable SavedPageState decode(ByteBuffer buffer, int format, int version) {
        return format == CHROMIUM_FORMAT ? new WebContentsState(buffer, version) : null;
    }
}

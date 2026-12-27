package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.nio.ByteBuffer;

@NullMarked
public interface SavedPageStateCodec {
    int CHROMIUM_FORMAT = 0;
    int WEBVIEW_FORMAT = 1;

    int getFormat(SavedPageState state);

    @Nullable SavedPageState decode(ByteBuffer buffer, int format, int version);
}

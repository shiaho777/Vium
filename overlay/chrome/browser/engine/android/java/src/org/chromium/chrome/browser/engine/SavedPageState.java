package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.nio.ByteBuffer;

@NullMarked
public interface SavedPageState {
    ByteBuffer buffer();

    int format();

    int version();

    default boolean isEmpty() {
        return buffer().limit() == 0;
    }

    @Nullable String getDisplayTitleFromState();

    @Nullable String getVirtualUrlFromState();

    @Nullable String getFallbackUrlForRestorationFailure();

    void setFallbackUrlForRestorationFailure(String url);

    SavedPageState copyForStorage();
}

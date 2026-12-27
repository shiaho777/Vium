package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public record PageExternalNavigation(
        String url,
        long navigationChainId,
        boolean redirect,
        boolean hasUserGesture,
        @Nullable Integer browserTransition) {}

package org.chromium.chrome.browser.tab;

import org.chromium.build.annotations.NullMarked;
import org.chromium.url.GURL;

@NullMarked
public record TabNavigation(
        GURL url,
        boolean inPrimaryMainFrame,
        boolean sameDocument,
        boolean committed,
        boolean errorPage,
        boolean failed,
        boolean pdf,
        boolean back,
        boolean forward) {}

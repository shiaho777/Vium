package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;

@NullMarked
public record PrimaryPageNavigation(
        String url,
        boolean sameDocument,
        boolean committed,
        boolean errorPage,
        boolean failed,
        boolean back,
        boolean forward,
        boolean browserPage) {
    public PrimaryPageNavigation(
            String url,
            boolean sameDocument,
            boolean committed,
            boolean errorPage,
            boolean failed,
            boolean back,
            boolean forward) {
        this(url, sameDocument, committed, errorPage, failed, back, forward, false);
    }
}

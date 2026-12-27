package org.chromium.chrome.browser.engine;

import android.view.View;

import org.chromium.build.annotations.NullMarked;

@NullMarked
public record PageLinkContextMenu(
        View view, String pageUrl, String linkUrl, String linkText, int xDp, int yDp) {}

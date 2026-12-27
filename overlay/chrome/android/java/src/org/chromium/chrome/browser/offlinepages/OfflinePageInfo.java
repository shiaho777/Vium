package org.chromium.chrome.browser.offlinepages;

import org.chromium.build.annotations.NullMarked;

@NullMarked
public record OfflinePageInfo(String url, long createdMillis, boolean trusted) {}

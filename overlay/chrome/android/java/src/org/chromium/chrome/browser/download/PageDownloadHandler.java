package org.chromium.chrome.browser.download;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PageDownloadRequest;
import org.chromium.chrome.browser.tab.Tab;

@NullMarked
public interface PageDownloadHandler {
    void handlePageDownload(Tab tab, PageDownloadRequest request);

    static @Nullable PageDownloadHandler get() {
        return Holder.INSTANCE;
    }

    final class Holder {
        private static final @Nullable PageDownloadHandler INSTANCE =
                ServiceLoaderUtil.maybeCreate(PageDownloadHandler.class);

        private Holder() {}
    }
}

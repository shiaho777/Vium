package org.chromium.content_public.browser;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.base.ThreadUtils;
import org.chromium.build.annotations.NullMarked;

@NullMarked
final class BrowserStartupControllerProvider {
    private BrowserStartupControllerProvider() {}

    static BrowserStartupController getInstance() {
        ThreadUtils.assertOnUiThread();
        return Holder.INSTANCE;
    }

    private static final class Holder {
        static final BrowserStartupController INSTANCE = loadController();

        private static BrowserStartupController loadController() {
            var controller = ServiceLoaderUtil.maybeCreate(BrowserStartupController.class);
            if (controller == null) {
                throw new IllegalStateException("Browser startup controller is missing");
            }
            return controller;
        }
    }
}

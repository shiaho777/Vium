package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;

import java.util.function.BiConsumer;

@NullMarked
public final class PageHttpAuthRequest {
    private final String mHost;
    private final boolean mInsecure;
    private final BiConsumer<String, String> mProceed;
    private final Runnable mCancel;

    public PageHttpAuthRequest(
            String host, boolean insecure, BiConsumer<String, String> proceed, Runnable cancel) {
        mHost = host;
        mInsecure = insecure;
        mProceed = proceed;
        mCancel = cancel;
    }

    public String getHost() {
        return mHost;
    }

    public boolean isInsecure() {
        return mInsecure;
    }

    public void proceed(String username, String password) {
        mProceed.accept(username, password);
    }

    public void cancel() {
        mCancel.run();
    }
}

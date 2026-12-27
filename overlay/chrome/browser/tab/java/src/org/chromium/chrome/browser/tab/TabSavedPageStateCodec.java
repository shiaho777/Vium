package org.chromium.chrome.browser.tab;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.SavedPageState;
import org.chromium.chrome.browser.engine.SavedPageStateCodec;
import org.chromium.chrome.browser.engine.webview.WebViewPageStateCodec;

import java.nio.ByteBuffer;

@NullMarked
public final class TabSavedPageStateCodec implements SavedPageStateCodec {
    private final SavedPageStateCodec mChromiumCodec = new ChromiumSavedPageStateCodec();
    private final SavedPageStateCodec mWebViewCodec = new WebViewPageStateCodec();

    @Override
    public int getFormat(SavedPageState state) {
        return switch (state.format()) {
            case CHROMIUM_FORMAT -> mChromiumCodec.getFormat(state);
            case WEBVIEW_FORMAT -> mWebViewCodec.getFormat(state);
            default -> throw new IllegalArgumentException("Unknown saved page format");
        };
    }

    @Override
    public @Nullable SavedPageState decode(ByteBuffer buffer, int format, int version) {
        return switch (format) {
            case CHROMIUM_FORMAT -> mChromiumCodec.decode(buffer, format, version);
            case WEBVIEW_FORMAT -> mWebViewCodec.decode(buffer, format, version);
            default -> null;
        };
    }
}

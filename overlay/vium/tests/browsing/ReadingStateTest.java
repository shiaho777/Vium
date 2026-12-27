package org.chromium.chrome.browser.engine.webview;

import android.os.Bundle;

import org.chromium.chrome.browser.engine.NavigationRequest;
import org.chromium.chrome.browser.engine.SavedPageState;
import org.chromium.chrome.browser.engine.webview.WebViewPageStateCodec.BrowserPageEntry;
import org.chromium.chrome.browser.engine.webview.WebViewPageStateCodec.PageState;

import java.nio.ByteBuffer;
import java.util.Map;

public final class ReadingStateTest {
    private static final String URL = "https://reading.test/path";
    private static final WebViewPageStateCodec CODEC = new WebViewPageStateCodec();

    private static PageState restore(SavedPageState state) {
        var saved = state.copyForStorage();
        ByteBuffer bytes = saved.buffer();
        int start = bytes.position();
        var decoded = (PageState) CODEC.decode(bytes, saved.format(), saved.version());
        assert bytes.position() == start;
        assert decoded != null && decoded.version() == state.version();
        assert decoded.buffer().equals(state.buffer());
        return decoded;
    }

    public static void main(String[] args) {
        var history = new Bundle();
        byte[] original = {4, 8, 15, 16};
        history.putByteArray("history", original);
        var ntp = Map.of(WebViewPageStateCodec.BROWSER_PAGE_ENTRY_PREFIX + "1",
                new BrowserPageEntry("chrome://newtab/", "New tab", Map.of("section", "3")));
        var old = restore(WebViewPageStateCodec.capture("test", null, URL, "A", history, null, Map.of()));
        assert old.version() == 1 && old.scrollY == 0;
        assert WebViewPageStateCodec.canKeep(old, URL);
        var mixed = restore(WebViewPageStateCodec.capture("test", "p", URL, "B", history, null, ntp));
        assert mixed.version() == 2 && mixed.browserPages.equals(ntp);
        var opaque = new NavigationRequest(URL, 1, 0, null, null, false, true);
        var pending = restore(mixed.withPending(opaque, "next"));
        assert pending.version() == 3 && pending.pending.hasOpaqueInitiator;
        assert !WebViewPageStateCodec.canKeep(pending, URL);

        var first = WebViewPageStateCodec.capture("test", "p", URL, "C", history, null, ntp, 731);
        var second = WebViewPageStateCodec.capture("test", "p", URL, "D", history, null, Map.of(), 28);
        original[0] = 0;
        var reopened = restore(first);
        assert reopened.version() == 4 && reopened.scrollY == 731;
        assert restore(second).scrollY == 28;
        assert reopened.historyBundle().getByteArray("history")[0] == 4;
        assert reopened.browserPages.equals(ntp) && reopened.profile.equals("p");
        assert WebViewPageStateCodec.canKeep(reopened, URL);
        assert !WebViewPageStateCodec.canKeep(reopened, URL + "/next");
        var post = new NavigationRequest(URL, 1, 0, null, new byte[] {1}, false);
        var replacement = restore(first.withPending(post, "next"));
        assert replacement.scrollY == 0 && replacement.pending.hasPostData();
        assert !WebViewPageStateCodec.canKeep(replacement, URL);
        var partial = restore(WebViewPageStateCodec.capture(
                "test", null, URL, "E", new Bundle(), null, ntp, 640));
        assert partial.scrollY == 0 && !WebViewPageStateCodec.canKeep(partial, URL);
        assert !WebViewPageStateCodec.canKeep(null, URL);

        var encoded = first.buffer();
        int length = encoded.remaining();
        for (int end = 0; end < length; end++) {
            assert CODEC.decode(encoded.duplicate().limit(end), first.format(), first.version()) == null;
        }
        var broken = ByteBuffer.allocate(length).put(encoded).putInt(length - 4, -1).flip();
        assert CODEC.decode(broken, first.format(), first.version()) == null;
        assert CODEC.decode(first.buffer(), first.format(), 5) == null;
        assert CODEC.decode(first.buffer(), first.format(), 2) == null;
        System.out.println("PASS versions 1-4, independent reading positions, history, pending requests, "
                + length + " truncated snapshots, invalid offsets and versions");
    }
}

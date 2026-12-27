package org.chromium.chrome.browser.engine.webview;

import android.os.Bundle;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.NavigationRequest;
import org.chromium.chrome.browser.engine.SavedPageState;
import org.chromium.chrome.browser.engine.SavedPageStateCodec;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@NullMarked
public final class WebViewPageStateCodec implements SavedPageStateCodec {
    private static final int LEGACY_VERSION = 1;
    private static final int BROWSER_PAGES_VERSION = 2;
    private static final int OPAQUE_NAVIGATION_VERSION = 3;
    private static final int READING_POSITION_VERSION = 4;
    static final String BROWSER_PAGE_ENTRY_PREFIX = "data:text/html;vium-page=";
    private static final int MAGIC = 0x5649554d;
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int MAX_BUNDLE_ENTRIES = 16;

    record BrowserPageEntry(String url, @Nullable String title, Map<String, String> values) {
        BrowserPageEntry {
            values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
        }
    }

    static final class PageState implements SavedPageState {
        private final byte[] mEncoded;
        private final Map<String, byte[]> mHistory;
        final String provider;
        final @Nullable String profile;
        final @Nullable String url;
        final @Nullable String title;
        final @Nullable NavigationRequest pending;
        final Map<String, BrowserPageEntry> browserPages;
        final int scrollY;
        private @Nullable String mFallbackUrl;

        private PageState(
                byte[] encoded,
                String provider,
                @Nullable String profile,
                @Nullable String url,
                @Nullable String title,
                Map<String, byte[]> history,
                @Nullable NavigationRequest pending,
                Map<String, BrowserPageEntry> browserPages,
                int scrollY) {
            mEncoded = encoded;
            this.scrollY = scrollY;
            this.provider = provider;
            this.profile = profile;
            this.url = url;
            this.title = title;
            mHistory = Collections.unmodifiableMap(new LinkedHashMap<>(history));
            this.pending = pending;
            this.browserPages = Collections.unmodifiableMap(new LinkedHashMap<>(browserPages));
        }

        Bundle historyBundle() {
            Bundle bundle = new Bundle();
            for (var entry : mHistory.entrySet()) {
                bundle.putByteArray(entry.getKey(), entry.getValue().clone());
            }
            return bundle;
        }

        boolean hasHistory() {
            return !mHistory.isEmpty();
        }

        @Nullable PageState withPending(NavigationRequest request, @Nullable String title) {
            return encode(provider, profile, url, title, mHistory, request, browserPages, 0);
        }

        @Override
        public ByteBuffer buffer() {
            return ByteBuffer.wrap(mEncoded).asReadOnlyBuffer();
        }

        @Override
        public int format() {
            return WEBVIEW_FORMAT;
        }

        @Override
        public int version() {
            if (scrollY > 0) return READING_POSITION_VERSION;
            if (pending != null && pending.hasOpaqueInitiator) return OPAQUE_NAVIGATION_VERSION;
            return browserPages.isEmpty() ? LEGACY_VERSION : BROWSER_PAGES_VERSION;
        }

        @Override
        public @Nullable String getDisplayTitleFromState() {
            return title;
        }

        @Override
        public @Nullable String getVirtualUrlFromState() {
            return pending == null ? url : pending.url;
        }

        @Override
        public @Nullable String getFallbackUrlForRestorationFailure() {
            return mFallbackUrl == null ? getVirtualUrlFromState() : mFallbackUrl;
        }

        @Override
        public void setFallbackUrlForRestorationFailure(String url) {
            mFallbackUrl = url;
        }

        @Override
        public SavedPageState copyForStorage() {
            var copy =
                    new PageState(
                            mEncoded,
                            provider,
                            profile,
                            url,
                            title,
                            mHistory,
                            pending,
                            browserPages,
                            scrollY);
            copy.mFallbackUrl = mFallbackUrl;
            return copy;
        }
    }

    static @Nullable PageState capture(
            String provider,
            @Nullable String profile,
            @Nullable String url,
            @Nullable String title,
            Bundle history,
            @Nullable NavigationRequest pending,
            Map<String, BrowserPageEntry> browserPages) {
        return capture(provider, profile, url, title, history, pending, browserPages, 0);
    }

    static @Nullable PageState capture(
            String provider,
            @Nullable String profile,
            @Nullable String url,
            @Nullable String title,
            Bundle history,
            @Nullable NavigationRequest pending,
            Map<String, BrowserPageEntry> browserPages,
            int scrollY) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        if (history.size() <= MAX_BUNDLE_ENTRIES) {
            int bytesLeft = MAX_BYTES;
            for (String key : history.keySet()) {
                byte[] value = history.getByteArray(key);
                if (value == null || value.length > bytesLeft) {
                    entries.clear();
                    break;
                }
                entries.put(key, value.clone());
                bytesLeft -= value.length;
            }
        }
        PageState state =
                encode(
                        provider,
                        profile,
                        url,
                        title,
                        entries,
                        pending,
                        entries.isEmpty() ? Collections.emptyMap() : browserPages,
                        pending == null && url != null && !entries.isEmpty() ? Math.max(0, scrollY) : 0);
        if (state == null && !entries.isEmpty()) {
            state =
                    encode(
                            provider,
                            profile,
                            url,
                            title,
                            Collections.emptyMap(),
                            pending,
                            Collections.emptyMap(),
                            0);
        }
        return state;
    }

    public static boolean canKeep(@Nullable SavedPageState state, String url) {
        return state instanceof PageState page && page.pending == null
                && page.hasHistory() && url.equals(page.url);
    }

    @Override
    public int getFormat(SavedPageState state) {
        if (!(state instanceof PageState))
            throw new IllegalArgumentException("Expected WebView state");
        return WEBVIEW_FORMAT;
    }

    @Override
    public @Nullable SavedPageState decode(ByteBuffer buffer, int format, int version) {
        if (format != WEBVIEW_FORMAT
                || (version != LEGACY_VERSION
                        && version != BROWSER_PAGES_VERSION
                        && version != OPAQUE_NAVIGATION_VERSION
                        && version != READING_POSITION_VERSION)
                || buffer.remaining() > MAX_BYTES) {
            return null;
        }
        byte[] bytes = new byte[buffer.remaining()];
        buffer.duplicate().get(bytes);
        ByteBuffer in = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        try {
            if (in.getInt() != MAGIC) return null;
            String provider = readString(in);
            String profile = readString(in);
            String url = readString(in);
            String title = readString(in);
            int count = in.getInt();
            if (provider == null || provider.isEmpty() || count < 0 || count > MAX_BUNDLE_ENTRIES) {
                return null;
            }
            Map<String, byte[]> history = new LinkedHashMap<>();
            for (int i = 0; i < count; i++) {
                String key = readString(in);
                byte[] value = readBytes(in);
                if (key == null || value == null || history.putIfAbsent(key, value) != null) {
                    return null;
                }
            }
            String pendingUrl = readString(in);
            NavigationRequest pending = null;
            if (pendingUrl != null) {
                pending =
                        new NavigationRequest(
                                pendingUrl,
                                in.getInt(),
                                in.getLong(),
                                readString(in),
                                readBytes(in),
                                in.get() != 0,
                                version == OPAQUE_NAVIGATION_VERSION);
            } else if (version == OPAQUE_NAVIGATION_VERSION) {
                return null;
            }
            Map<String, BrowserPageEntry> browserPages = Collections.emptyMap();
            if (version != LEGACY_VERSION) {
                int pageCount = in.getInt();
                if (pageCount < 0
                        || (version == BROWSER_PAGES_VERSION && pageCount == 0)
                        || (pageCount != 0 && history.isEmpty())
                        || pageCount > in.remaining() / 16) {
                    return null;
                }
                browserPages = new LinkedHashMap<>();
                for (int i = 0; i < pageCount; i++) {
                    String historyUrl = readString(in);
                    String pageUrl = readString(in);
                    String pageTitle = readString(in);
                    if (historyUrl == null
                            || !historyUrl.startsWith(BROWSER_PAGE_ENTRY_PREFIX)
                            || pageUrl == null
                            || pageUrl.isEmpty()
                            || browserPages.containsKey(historyUrl)) {
                        return null;
                    }
                    var values = new LinkedHashMap<String, String>();
                    int valueCount = in.getInt();
                    if (valueCount < 0 || valueCount > in.remaining() / 8) return null;
                    for (int j = 0; j < valueCount; j++) {
                        String key = readString(in);
                        String value = readString(in);
                        if (key == null
                                || value == null
                                || values.putIfAbsent(key, value) != null) {
                            return null;
                        }
                    }
                    browserPages.put(historyUrl, new BrowserPageEntry(pageUrl, pageTitle, values));
                }
            }
            int scrollY = 0;
            if (version == READING_POSITION_VERSION) {
                scrollY = in.getInt();
                if (scrollY <= 0 || url == null || pending != null || history.isEmpty()) return null;
            }
            if (in.hasRemaining() || (history.isEmpty() && url == null && pending == null)) {
                return null;
            }
            return new PageState(
                    bytes, provider, profile, url, title, history, pending, browserPages, scrollY);
        } catch (BufferUnderflowException | IllegalArgumentException failure) {
            return null;
        }
    }

    private static @Nullable PageState encode(
            String provider,
            @Nullable String profile,
            @Nullable String url,
            @Nullable String title,
            Map<String, byte[]> history,
            @Nullable NavigationRequest pending,
            Map<String, BrowserPageEntry> browserPages,
            int scrollY) {
        if (history.isEmpty() && url == null && pending == null) return null;
        try {
            var buffer = new ByteArrayOutputStream();
            var out = new DataOutputStream(buffer);
            out.writeInt(MAGIC);
            writeString(out, provider);
            writeString(out, profile);
            writeString(out, url);
            writeString(out, title);
            out.writeInt(history.size());
            for (var entry : history.entrySet()) {
                writeString(out, entry.getKey());
                writeBytes(out, entry.getValue());
                if (buffer.size() > MAX_BYTES) return null;
            }
            writeString(out, pending == null ? null : pending.url);
            if (pending != null) {
                out.writeInt(pending.transitionType);
                out.writeLong(pending.inputStartTimestamp);
                writeString(out, pending.verbatimHeaders);
                writeBytes(out, pending.copyPostData());
                out.writeBoolean(pending.removeExtraHeadersOnCrossOriginRedirect);
            }
            if (scrollY > 0 || !browserPages.isEmpty() || (pending != null && pending.hasOpaqueInitiator)) {
                out.writeInt(browserPages.size());
                for (var entry : browserPages.entrySet()) {
                    writeString(out, entry.getKey());
                    BrowserPageEntry page = entry.getValue();
                    writeString(out, page.url());
                    writeString(out, page.title());
                    out.writeInt(page.values().size());
                    for (var value : page.values().entrySet()) {
                        writeString(out, value.getKey());
                        writeString(out, value.getValue());
                    }
                }
            }
            if (scrollY > 0) out.writeInt(scrollY);
            if (buffer.size() > MAX_BYTES) return null;
            return new PageState(
                    buffer.toByteArray(),
                    provider,
                    profile,
                    url,
                    title,
                    history,
                    pending,
                    browserPages,
                    scrollY);
        } catch (IOException failure) {
            return null;
        }
    }

    private static void writeString(DataOutputStream out, @Nullable String value)
            throws IOException {
        writeBytes(out, value == null ? null : value.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeBytes(DataOutputStream out, byte @Nullable [] value)
            throws IOException {
        if (value != null && value.length > MAX_BYTES - out.size() - Integer.BYTES) {
            throw new IOException("WebView state exceeds its size limit");
        }
        out.writeInt(value == null ? -1 : value.length);
        if (value != null) out.write(value);
    }

    private static @Nullable String readString(ByteBuffer in) {
        byte[] bytes = readBytes(in);
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    private static byte @Nullable [] readBytes(ByteBuffer in) {
        int size = in.getInt();
        if (size == -1) return null;
        if (size < 0 || size > in.remaining())
            throw new IllegalArgumentException("Invalid field size");
        byte[] bytes = new byte[size];
        in.get(bytes);
        return bytes;
    }
}

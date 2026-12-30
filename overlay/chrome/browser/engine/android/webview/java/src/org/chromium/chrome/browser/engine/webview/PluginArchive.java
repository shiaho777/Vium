package org.chromium.chrome.browser.engine.webview;

import android.os.SystemClock;
import android.util.Base64;

import org.chromium.net.ChromiumNetworkAdapter;
import org.chromium.net.NetworkTrafficAnnotationTag;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PluginArchive {
    private static final NetworkTrafficAnnotationTag TRAFFIC =
            NetworkTrafficAnnotationTag.createComplete("vium_offline_resources", """
                    semantics {
                      sender: "Vium"
                      description: "Fetch public images, fonts and styles for an offline page."
                      trigger: "The user saves the current page for offline reading."
                      data: "Resource URLs from the document and its stylesheets."
                      destination: WEBSITE
                    }
                    policy {
                      cookies_allowed: NO
                      setting: "Only requested when saving an offline page."
                      policy_exception_justification: "Requires explicit user action."
                    }
                    """);
    private static final Pattern SLOT = Pattern.compile("vium-asset-(\\d{1,3})-end");
    private static final Pattern CSS = Pattern.compile(
            "(?i)(@import\\s+(?:url\\(\\s*)?|url\\(\\s*)['\"]?([^'\"()\\s]+)['\"]?\\s*\\)?");
    private static final Pattern END_STYLE = Pattern.compile("(?i)</style");
    private static final Set<String> IMAGES = Set.of("image/jpeg", "image/png", "image/webp",
            "image/gif", "image/avif", "image/bmp", "image/x-icon");
    private static final Set<String> FONTS = Set.of("font/woff", "font/woff2", "font/ttf", "font/otf",
            "application/font-woff", "application/font-sfnt", "application/x-font-ttf");
    private final URI mPage;
    private JSONObject mResources;
    private final HashMap<String,String> mCache = new HashMap<>();
    private final long mDeadline = SystemClock.elapsedRealtime() + 20000;
    private int mBytes = 8_000_000;
    private int mRequests = 64;

    PluginArchive(String url) {
        mPage = URI.create(url);
    }

    String inline(String data) throws JSONException, IOException {
        JSONObject snapshot = new JSONObject(data);
        mResources = snapshot.optJSONObject("resources");
        JSONArray assets = snapshot.getJSONArray("assets");
        String html = snapshot.getString("html");
        if (assets.length() > 512 || html.length() > PluginDocument.LIMIT) throw new IOException();
        Matcher slots = SLOT.matcher(html);
        StringBuffer out = new StringBuffer();
        int room = PluginDocument.LIMIT - html.length();
        while (slots.find()) {
            JSONArray item = assets.optJSONArray(Integer.parseInt(slots.group(1)));
            if (item == null) continue;
            String kind = item.getString(0);
            String ref = item.getString(1);
            String value = kind.equals("import") ? imported(mPage, ref, 1) : resource(mPage, ref, kind, 0);
            if (value.length() > room) value = "";
            room -= value.length();
            slots.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        return slots.appendTail(out).toString();
    }

    private String resource(URI base, String ref, String kind, int depth) {
        if (depth > 3 || ref.length() > 4096 || ref.isEmpty()) return "";
        try {
            URI target = base.resolve(ref);
            String key = kind + "|" + target;
            String cached = mCache.get(key);
            if (cached != null) return cached;
            if (mRequests <= 0 || mBytes <= 0 || SystemClock.elapsedRealtime() >= mDeadline) return "";
            mCache.put(key, "");
            String value = captured(target, kind, depth);
            if (value.isEmpty()) value = download(target, kind, depth, 0);
            mCache.put(key, value);
            return value;
        } catch (IOException | RuntimeException ignored) {
            return "";
        }
    }

    private String captured(URI target, String kind, int depth) {
        JSONArray cached = mResources == null ? null : mResources.optJSONArray(target.toString());
        if (cached == null || !"https".equalsIgnoreCase(target.getScheme())
                || target.getRawUserInfo() != null) return "";
        String mime = cached.optString(0);
        String data = cached.optString(1);
        if (kind.equals("css")) {
            if (!mime.equals("text/css") || data.length() > 524288) return "";
            return stylesheet(target, data, depth);
        }
        if (!IMAGES.contains(mime) && !(kind.equals("file") && FONTS.contains(mime))) return "";
        String prefix = "data:" + mime + ";base64,";
        if (!data.startsWith(prefix) || data.length() > 5400000) return "";
        for (int i = prefix.length(); i < data.length(); i++) {
            char c = data.charAt(i);
            if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '+' || c == '/' || c == '=')) return "";
        }
        return data;
    }

    private boolean allowed(URI uri) throws IOException {
        String host = uri.getHost();
        if (host == null || uri.getRawUserInfo() != null ||
                !("https".equalsIgnoreCase(uri.getScheme()) ||
                ("http".equalsIgnoreCase(uri.getScheme()) && "http".equalsIgnoreCase(mPage.getScheme())))) return false;
        if (host.equalsIgnoreCase(mPage.getHost())) return true;
        for (var address : InetAddress.getAllByName(host)) {
            byte[] bytes = address.getAddress();
            if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isSiteLocalAddress()
                    || address.isLinkLocalAddress() || address.isMulticastAddress()
                    || (bytes.length == 16 && (bytes[0] & 254) == 252)
                    || (bytes.length == 4 && bytes[0] == 100 && (bytes[1] & 192) == 64)) return false;
        }
        return true;
    }

    private String download(URI uri, String kind, int depth, int redirects) throws IOException {
        if (redirects > 3 || mRequests-- <= 0 || !allowed(uri)) return "";
        int timeout = (int)Math.min(3500, mDeadline - SystemClock.elapsedRealtime());
        if (timeout <= 0) return "";
        HttpURLConnection request = (HttpURLConnection) ChromiumNetworkAdapter.openConnection(uri.toURL(), TRAFFIC);
        request.setInstanceFollowRedirects(false);
        request.setConnectTimeout(timeout);
        request.setReadTimeout(timeout);
        request.setUseCaches(false);
        request.setAllowUserInteraction(false);
        request.setRequestProperty("Cookie", "");
        request.setRequestProperty("Authorization", "");
        try {
            int code = request.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = request.getHeaderField("Location");
                if (location == null) return "";
                URI next = uri.resolve(location);
                if ("https".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(next.getScheme())) return "";
                return download(next, kind, depth, redirects + 1);
            }
            if (code != 200) return "";
            String mime = request.getContentType().split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
            boolean style = kind.equals("css");
            if (style ? !mime.equals("text/css") :
                    !IMAGES.contains(mime) && !(kind.equals("file") && FONTS.contains(mime))) return "";
            int limit = Math.min(mBytes, style ? 524288 : 4_000_000);
            if (request.getContentLengthLong() > limit) return "";
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            try (var input = request.getInputStream()) {
                byte[] buffer = new byte[16384];
                int n;
                while ((n = input.read(buffer)) != -1) {
                    mBytes -= n;
                    if (data.size() + n > limit || SystemClock.elapsedRealtime() >= mDeadline) return "";
                    data.write(buffer, 0, n);
                }
            }
            if (style) return stylesheet(uri, new String(data.toByteArray(), StandardCharsets.UTF_8), depth);
            return "data:" + mime + ";base64," + Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP);
        } finally {
            request.disconnect();
        }
    }

    private String imported(URI base, String ref, int depth) {
        String css = resource(base, ref, "css", depth);
        return css.isEmpty() ? "" : "data:text/css;base64,"
                + Base64.encodeToString(css.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    private String stylesheet(URI uri, String css, int depth) {
        Matcher matcher = CSS.matcher(css);
        StringBuffer result = new StringBuffer();
        int room = PluginDocument.LIMIT - css.length();
        while (matcher.find()) {
            String ref = matcher.group(2);
            if (ref.startsWith("#") || ref.regionMatches(true, 0, "data:", 0, 5)) continue;
            boolean nested = matcher.group(1).startsWith("@");
            String value = nested ? imported(uri, ref, depth + 1) : resource(uri, ref, "file", depth + 1);
            if (value.length() > room) value = "";
            room -= value.length();
            matcher.appendReplacement(result, Matcher.quoteReplacement((nested ? "@import " : "") + "url('" + value + "')"));
        }
        return END_STYLE.matcher(matcher.appendTail(result)).replaceAll(Matcher.quoteReplacement("<\\/style"));
    }
}

package org.chromium.chrome.browser.engine.webview;

import android.net.Uri;
import android.webkit.WebView;

import org.json.JSONObject;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.Locale;

@NullMarked
final class WebViewPageZoom {
    private static final String APPLY_SCALE =
            """
            ((host, scale) => {
              if ((location.protocol !== 'https:' && location.protocol !== 'http:') ||
                  location.hostname.toLowerCase() !== host) return;
              const root = document.documentElement;
              if (!root || !root.style) return;
              const key = Symbol.for('org.chromium.vium.pageZoom');
              const style = root.style;
              const previous = root[key];
              if (previous && style.getPropertyValue('zoom') === previous.applied &&
                  style.getPropertyPriority('zoom') === 'important') {
                style.setProperty('zoom', previous.value, previous.priority);
              }
              delete root[key];
              if (scale === 1) return;
              const value = style.getPropertyValue('zoom');
              const priority = style.getPropertyPriority('zoom');
              const computed = getComputedStyle(root).zoom;
              const parsed = Number.parseFloat(computed);
              const base = Number.isFinite(parsed) && parsed > 0
                  ? parsed / (computed.endsWith('%') ? 100 : 1) : 1;
              style.setProperty('zoom', String(scale * base), 'important');
              root[key] = {value, priority, applied: style.getPropertyValue('zoom')};
            })(
            """;

    private WebViewPageZoom() {}

    static @Nullable String getHost(@Nullable String url) {
        if (url == null) return null;
        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return null;
        String host = uri.getHost();
        return host == null || host.isEmpty() ? null : host.toLowerCase(Locale.ROOT);
    }

    static void apply(WebView view, String host, double scale) {
        if (!Double.isFinite(scale) || scale <= 0) return;
        view.evaluateJavascript(script(host, scale), null);
    }

    static String script(String host, double scale) {
        return APPLY_SCALE + JSONObject.quote(host) + "," + scale + ")";
    }
}

package org.chromium.chrome.browser.webapps;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import android.util.Base64;

import org.chromium.base.Callback;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.blink.mojom.DisplayMode;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.components.embedder_support.util.UrlUtilities;
import org.chromium.ui.util.ColorUtils;
import org.chromium.url.GURL;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

@NullMarked
record LocalWebAppManifest(
        GURL startUrl,
        GURL scope,
        GURL id,
        String title,
        String shortName,
        @DisplayMode.EnumType int displayMode,
        int orientation,
        long themeColor,
        long backgroundColor,
        @Nullable Bitmap icon,
        String iconUrl) {
    private static final int QUERY_TIMEOUT_MS = 3500;
    private static final int MAX_ICON_BYTES = 512 * 1024;
    private static final String START_SCRIPT = """
            (() => {
              const key = %s;
              const link = Array.from(document.querySelectorAll('link[rel]'))
                  .find(link => link.relList.contains('manifest'));
              const slot = {done: false, data: null};
              Object.defineProperty(globalThis, key, {value: slot, configurable: true});
              if (!link || !link.href) { slot.done = true; return true; }
              const controller = new AbortController();
              const deadline = setTimeout(() => controller.abort(), 2800);
              const url = (value, base) => {
                try {
                  const result = new URL(value, base);
                  return ['http:', 'https:'].includes(result.protocol) &&
                      !result.username && !result.password ? result : null;
                } catch (_) { return null; }
              };
              const text = value => typeof value === 'string' ? value.trim().slice(0, 256) : '';
              const color = value => {
                if (typeof value !== 'string' || !CSS.supports('color', value)) return null;
                const canvas = document.createElement('canvas');
                canvas.width = canvas.height = 1;
                const context = canvas.getContext('2d');
                context.fillStyle = value;
                context.fillRect(0, 0, 1, 1);
                const [r, g, b, a] = context.getImageData(0, 0, 1, 1).data;
                return (a << 24) | (r << 16) | (g << 8) | b;
              };
              (async () => {
                try {
                  if (!url(link.href, document.baseURI)) return;
                  const response = await fetch(link.href, {
                    mode: 'cors',
                    credentials: link.crossOrigin === 'use-credentials' ? 'include' : 'same-origin',
                    signal: controller.signal
                  });
                  if (!response.ok || !response.body || !url(response.url, location.href)) return;
                  let length = 0, chunks = [], reader = response.body.getReader();
                  while (true) {
                    const part = await reader.read();
                    if (part.done) break;
                    length += part.value.length;
                    if (length > 262144) { await reader.cancel(); return; }
                    chunks.push(part.value);
                  }
                  const bytes = new Uint8Array(length);
                  let offset = 0;
                  for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length; }
                  const manifest = JSON.parse(new TextDecoder().decode(bytes));
                  if (!manifest || typeof manifest !== 'object' || Array.isArray(manifest)) return;
                  let start = typeof manifest.start_url === 'string' ? url(manifest.start_url, response.url) : null;
                  if (!start || start.origin !== location.origin) start = url(location.href, location.href);
                  if (!start) return;
                  let scope = typeof manifest.scope === 'string' ? url(manifest.scope, response.url) : null;
                  if (!scope || scope.origin !== start.origin || !start.pathname.startsWith(scope.pathname)) {
                    scope = new URL('.', start);
                  }
                  scope.search = ''; scope.hash = '';
                  let id = typeof manifest.id === 'string' ? url(manifest.id, start.origin) : null;
                  if (!id || id.origin !== start.origin) id = new URL(start);
                  id.hash = '';
                  const supported = ['fullscreen', 'standalone', 'minimal-ui', 'browser'];
                  let display = Array.isArray(manifest.display_override)
                      ? manifest.display_override.find(mode => supported.includes(mode)) : null;
                  if (!display) display = supported.includes(manifest.display) ? manifest.display : 'browser';
                  slot.data = {
                    start: start.href, scope: scope.href, id: id.href,
                    name: text(manifest.name), shortName: text(manifest.short_name),
                    display, orientation: text(manifest.orientation),
                    theme: color(manifest.theme_color), background: color(manifest.background_color),
                    icon: '', iconUrl: ''
                  };
                  const icons = Array.isArray(manifest.icons) ? manifest.icons.slice(0, 40) : [];
                  for (const entry of icons) {
                    if (controller.signal.aborted) break;
                    if (!entry || typeof entry.src !== 'string') continue;
                    const source = url(entry.src, response.url);
                    if (!source) continue;
                    try {
                      const image = new Image();
                      if (source.origin !== location.origin) image.crossOrigin = 'anonymous';
                      image.src = source.href;
                      await Promise.race([image.decode(), new Promise((_, reject) => {
                        controller.signal.addEventListener('abort', () => reject(new Error('timeout')), {once: true});
                      })]);
                      if (!image.naturalWidth || !image.naturalHeight) continue;
                      const canvas = document.createElement('canvas');
                      const scale = 192 / Math.max(image.naturalWidth, image.naturalHeight);
                      canvas.width = Math.max(1, Math.round(image.naturalWidth * scale));
                      canvas.height = Math.max(1, Math.round(image.naturalHeight * scale));
                      canvas.getContext('2d').drawImage(image, 0, 0, canvas.width, canvas.height);
                      slot.data.icon = canvas.toDataURL('image/png').split(',')[1];
                      slot.data.iconUrl = source.href;
                      break;
                    } catch (_) { if (controller.signal.aborted) break; }
                  }
                } catch (_) {
                } finally {
                  clearTimeout(deadline);
                  slot.done = true;
                }
              })();
              return true;
            })()
            """;
    private static final String READ_SCRIPT = """
            (() => {
              const key = %s;
              const slot = globalThis[key];
              if (!slot) return null;
              if (!slot.done && !%s) return {pending: true};
              delete globalThis[key];
              return slot.data;
            })()
            """;

    static void query(Tab tab, GURL expectedUrl, Callback<@Nullable LocalWebAppManifest> callback) {
        String key = JSONObject.quote("__vium_manifest_" + UUID.randomUUID());
        long deadline = SystemClock.elapsedRealtime() + QUERY_TIMEOUT_MS;
        tab.getPageSession().evaluatePageScript(expectedUrl.getSpec(), START_SCRIPT.formatted(key), result -> {
            if (!"true".equals(result)) {
                callback.onResult(null);
                return;
            }
            poll(tab, expectedUrl, key, deadline, callback);
        });
    }

    private static void poll(Tab tab, GURL expectedUrl, String key, long deadline,
            Callback<@Nullable LocalWebAppManifest> callback) {
        if (tab.isDestroyed() || !expectedUrl.equals(tab.getUrl())) {
            callback.onResult(null);
            return;
        }
        boolean timedOut = SystemClock.elapsedRealtime() >= deadline;
        tab.getPageSession().evaluatePageScript(expectedUrl.getSpec(), READ_SCRIPT.formatted(key, timedOut), result -> {
            if (result == null || "null".equals(result)) {
                callback.onResult(null);
                return;
            }
            try {
                JSONObject metadata = new JSONObject(result);
                if (metadata.optBoolean("pending") && !timedOut) {
                    PostTask.postDelayedTask(TaskTraits.UI_DEFAULT,
                            () -> poll(tab, expectedUrl, key, deadline, callback), 100);
                    return;
                }
                callback.onResult(parse(expectedUrl, metadata));
            } catch (JSONException malformed) {
                callback.onResult(null);
            }
        });
    }

    private static @Nullable LocalWebAppManifest parse(GURL expectedUrl, JSONObject metadata) {
        GURL start = new GURL(metadata.optString("start"));
        GURL scope = new GURL(metadata.optString("scope"));
        GURL id = new GURL(metadata.optString("id"));
        if (!sameOrigin(expectedUrl, start) || !sameOrigin(expectedUrl, scope)
                || !sameOrigin(expectedUrl, id)
                || !UrlUtilities.isUrlWithinScope(start.getSpec(), scope.getSpec())) return null;
        String title = metadata.optString("name").strip();
        String shortName = metadata.optString("shortName").strip();
        if (title.isEmpty()) title = shortName;
        if (shortName.isEmpty()) shortName = title;
        if (title.length() > 256 || shortName.length() > 256) return null;
        Bitmap icon = decodeIcon(metadata.optString("icon"));
        GURL iconUrl = new GURL(metadata.optString("iconUrl"));
        return new LocalWebAppManifest(start, scope, id, title, shortName,
                WebApkIntentDataProviderFactory.displayModeFromString(metadata.optString("display")),
                WebApkIntentDataProviderFactory.orientationFromString(metadata.optString("orientation")),
                metadata.optLong("theme", ColorUtils.INVALID_COLOR),
                metadata.optLong("background", ColorUtils.INVALID_COLOR), icon,
                iconUrl.isValid() && UrlUtilities.isHttpOrHttps(iconUrl) && icon != null
                        ? iconUrl.getSpec() : "");
    }

    private static boolean sameOrigin(GURL expected, GURL url) {
        return url.isValid() && UrlUtilities.isHttpOrHttps(url) && url.getUsername().isEmpty()
                && url.getPassword().isEmpty() && expected.getOrigin().equals(url.getOrigin());
    }

    private static @Nullable Bitmap decodeIcon(String value) {
        if (value.isEmpty() || value.length() > MAX_ICON_BYTES * 2) return null;
        try {
            byte[] bytes = Base64.decode(value, Base64.DEFAULT);
            if (bytes.length > MAX_ICON_BYTES) return null;
            var bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                    || bounds.outWidth > 512 || bounds.outHeight > 512) return null;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    boolean isCrafted() {
        return !title.isEmpty() && icon != null && displayMode != DisplayMode.BROWSER
                && displayMode != DisplayMode.UNDEFINED;
    }
}

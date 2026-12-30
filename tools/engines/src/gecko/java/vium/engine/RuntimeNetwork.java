package vium.engine;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.ProxyInfo;
import android.net.Uri;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;

final class RuntimeNetwork {
    private RuntimeNetwork() {}

    static GeckoRuntime create(Context context) {
        var builder = new GeckoRuntimeSettings.Builder().enterpriseRootsEnabled(true);
        var network = context.getSystemService(ConnectivityManager.class);
        ProxyInfo proxy = network == null ? null : network.getDefaultProxy();
        if (proxy == null || !proxy.isValid() || !Uri.EMPTY.equals(proxy.getPacFileUrl())
                || proxy.getHost() == null || proxy.getPort() < 1) {
            return GeckoRuntime.create(context, builder.build());
        }
        var bypass = new ArrayList<String>(List.of("localhost", "127.0.0.1", "::1"));
        for (String host : proxy.getExclusionList()) {
            if (!host.isEmpty()) bypass.add(host.startsWith("*.") ? host.substring(1) : host);
        }
        var prefs = Map.of("network.proxy.type", 1,
                "network.proxy.http", proxy.getHost(), "network.proxy.http_port", proxy.getPort(),
                "network.proxy.ssl", proxy.getHost(), "network.proxy.ssl_port", proxy.getPort(),
                "network.proxy.no_proxies_on", String.join(",", bypass));
        File file = new File(context.getCacheDir(), "runtime-network.yaml");
        try {
            Files.write(file.toPath(), new JSONObject(Map.of("prefs", prefs)).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return GeckoRuntime.create(context, builder.configFilePath(file.getPath()).build());
        } catch (IOException error) {
            throw new IllegalStateException(error);
        } finally {
            file.delete();
        }
    }
}

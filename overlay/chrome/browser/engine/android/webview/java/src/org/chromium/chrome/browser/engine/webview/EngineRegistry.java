package org.chromium.chrome.browser.engine.webview;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Base64;

import java.security.MessageDigest;
import java.util.List;

public final class EngineRegistry {
    public static final String SYSTEM = "system";
    public static final String ACTION = "vium.engine.BIND_V1";
    public static final String SERVICE = "vium.engine.EngineService";
    public static final List<String> IDS = List.of("gecko", "chromium", "webkit", "servo");
    public static final String CERTIFICATE = "N9wx8OxtnMMRq+Oz34qPmv636lWJRURW0hmZzS6UrFg=";

    private EngineRegistry() {}

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("vium_engines", Context.MODE_PRIVATE);
    }

    static boolean isPluginPackage(String provider) {
        for (String id : IDS) {
            if (packageName(id).equals(provider)) return true;
        }
        return false;
    }

    public static String packageName(String id) { return "vium.engine." + id; }

    public static Intent service(String id) {
        return new Intent(ACTION).setComponent(new ComponentName(packageName(id), SERVICE));
    }

    public static boolean trusted(byte[] certificate) {
        try {
            return MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(certificate),
                    Base64.decode(CERTIFICATE, 0));
        } catch (java.security.GeneralSecurityException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static boolean supportsDevice(String id) {
        if (Build.VERSION.SDK_INT < 30 || !java.util.Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a"))
            return false;
        if ("webkit".equals(id) && Build.VERSION.SDK_INT < 31) return false;
        return IDS.contains(id);
    }

    public static boolean supportsBuild(String id,long build) {
        if (!supportsDevice(id)) return false;
        if (android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE) == 4096) return true;
        return switch (id) {
            case "webkit" -> build >= 7;
            case "servo" -> build >= 8;
            default -> true;
        };
    }

    public static boolean valid(PackageInfo info, String id) {
        if (info == null || !supportsBuild(id,info.getLongVersionCode()) || !packageName(id).equals(info.packageName)
                || info.signingInfo == null || info.services == null || info.applicationInfo == null
                || info.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT) return false;
        var signatures = info.signingInfo.getApkContentsSigners();
        if (signatures.length != 1 || !trusted(signatures[0].toByteArray())) return false;
        for (var item : info.services) {
            if (SERVICE.equals(item.name) && item.enabled && item.exported
                    && "vium.browser.permission.ENGINE".equals(item.permission)) return true;
        }
        return false;
    }

    public static PackageInfo installed(Context context, String id) {
        if (!supportsDevice(id)) return null;
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo info = pm.getPackageInfo(packageName(id),
                    PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_SERVICES | PackageManager.GET_META_DATA);
            return valid(info, id) && pm.resolveService(service(id), 0) != null ? info : null;
        } catch (PackageManager.NameNotFoundException | SecurityException failure) {
            return null;
        }
    }

    public record Capabilities(boolean scripts, boolean post, boolean nativeZoom,
            boolean nativeForms, boolean earlyTimeout, boolean isolatedProfiles, boolean privateMode,
            boolean dedicatedProcess, boolean protectedMedia, boolean zeroBasedFind, boolean siteStorage) {}

    public static Capabilities capabilities(PackageInfo info, String id) {
        boolean servo = "servo".equals(id);
        boolean isolated = false;
        boolean ephemeral = false;
        boolean storage = false;
        if (info != null && info.services != null && IDS.contains(id)) {
            for (var service : info.services) {
                if (SERVICE.equals(service.name) && service.metaData != null) {
                    storage = service.metaData.getInt("vium.engine.storage_api",0) >= 2;
                    isolated = service.metaData.getBoolean("vium.engine.isolated_profiles");
                    ephemeral = isolated || service.metaData.getBoolean("vium.engine.private_mode");
                }
            }
        }
        return new Capabilities(info != null && (!servo || info.getLongVersionCode() >= 8),
                "chromium".equals(id), servo, servo, servo || "webkit".equals(id), isolated, ephemeral,
                servo,servo,"chromium".equals(id),storage);
    }

    public static String host(String input) {
        if (input == null || input.isBlank() || input.length() > 64000) return null;
        try {
            String text = input.trim();
            if (text.indexOf((char)92) >= 0) return null;
            var uri = java.net.URI.create(text.contains("://") ? text : "https://" + text);
            if (!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme()))
                return null;
            String authority = uri.getRawAuthority();
            if (authority == null || authority.indexOf('@') >= 0 || authority.indexOf('%') >= 0) return null;
            int port = authority.lastIndexOf(':');
            if (port >= 0) {
                String digits = authority.substring(port + 1);
                if (!digits.matches("[0-9]{1,5}") || Integer.parseInt(digits) > 65535) return null;
                authority = authority.substring(0,port);
            }
            String name = java.net.IDN.toASCII(authority, java.net.IDN.USE_STD3_ASCII_RULES)
                    .toLowerCase(java.util.Locale.ROOT);
            if (name.endsWith(".")) name = name.substring(0,name.length()-1);
            return name.isEmpty() || name.length() > 253 ? null : name;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public static java.util.Map<String,String> rules(Context context) {
        var rules = new java.util.TreeMap<String,String>();
        prefs(context).getAll().forEach((key,value) -> {
            if (key.startsWith("site:") && value instanceof String id
                    && (SYSTEM.equals(id) || IDS.contains(id))) rules.put(key.substring(5),id);
        });
        return rules;
    }

    public static void route(Context context, String input, String id) {
        String name = host(input);
        if (name == null) throw new IllegalArgumentException();
        var edit = prefs(context).edit();
        if (id == null) edit.remove("site:" + name);
        else if (SYSTEM.equals(id) || installed(context,id) != null)
            edit.putString("site:" + name,id).remove("disabled:" + id);
        else throw new IllegalArgumentException();
        edit.apply();
    }

    static String forUrl(Context context, String url) {
        String name = null;
        if (url != null && (url.startsWith("https://") || url.startsWith("http://"))) {
            var address = android.net.Uri.parse(url);
            if (address.getUserInfo() == null && address.getHost() != null) name = host(address.getHost());
        }
        if (name == null) return selected(context);
        var store = prefs(context);
        String id = store.getString("site:" + name,null);
        if (id == null) return selected(context);
        if (SYSTEM.equals(id) || store.getBoolean("disabled:" + id,false)) return SYSTEM;
        return installed(context,id) == null ? SYSTEM : id;
    }

    public static String selected(Context context) {
        var store = prefs(context);
        String id = store.getString("selected", SYSTEM);
        if (SYSTEM.equals(id) || installed(context, id) != null) return id;
        reset(context, id);
        return SYSTEM;
    }

    static void reset(Context context, String id) {
        var store = prefs(context);
        var edit = store.edit().putBoolean("disabled:" + id,true);
        if (id.equals(store.getString("selected", SYSTEM))) edit.remove("selected").putString("failed",id);
        edit.apply();
    }

    public static void select(Context context, String id) {
        if (SYSTEM.equals(id) || installed(context, id) != null) {
            prefs(context).edit().putString("selected", id).remove("disabled:" + id).remove("failed").apply();
        }
    }
}

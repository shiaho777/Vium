package org.chromium.chrome.browser.local;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.util.Base64;

import org.chromium.chrome.browser.engine.webview.EngineRegistry;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import org.chromium.net.ChromiumNetworkAdapter;
import org.chromium.net.NetworkTrafficAnnotationTag;

import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

final class EngineStore {
    private static final NetworkTrafficAnnotationTag TRAFFIC =
            NetworkTrafficAnnotationTag.createComplete("vium_engine_store", """
                    semantics {
                      sender: "Vium"
                      description: "Fetch signed engine catalog and selected plugin packages."
                      trigger: "User opens engine settings or starts an engine download."
                      data: "Engine package name and build number."
                      destination: WEBSITE
                    }
                    policy {
                      cookies_allowed: NO
                      setting: "Users can choose the download source in Browser engine."
                      policy_exception_justification: "Only available by direct user request."
                    }
                    """);
    static final String ORIGIN = "https://github.com/shiaho777/Vium/releases/download/engines-v1/";
    static final String MIRROR = "https://v6.gh-proxy.org/" + ORIGIN;
    static final int MAX = 384 * 1024 * 1024;
    private final Context mContext;
    private final File mRoot;
    volatile boolean paused;
    volatile boolean canceled;
    volatile long bytes;
    volatile String source = "";

    record EnginePackage(String id, String version, long build, File apk) {}

    EngineStore(Context context) {
        mContext = context.getApplicationContext();
        mRoot = new File(mContext.getCacheDir(),"webapks/engines");
    }

    boolean hasPackage(String id,long build) {
        return EngineRegistry.IDS.contains(id) && build > 0 && new File(mRoot,id + "-" + build + ".apk").isFile();
    }

    long resumable(JSONObject entry) {
        String file = entry.optString("file");
        if (!file.equals(entry.optString("id") + "-" + entry.optLong("build") + ".zip")) return 0;
        long bytes = new File(mRoot,file + ".part").length();
        return bytes > 0 && bytes <= entry.optLong("size") ? bytes : 0;
    }

    EnginePackage recover(String id,long build) throws Exception {
        if (!EngineRegistry.IDS.contains(id) || build < 1) throw new SecurityException();
        File file = new File(mRoot,id + "-" + build + ".apk");
        String expected = EngineRegistry.prefs(mContext).getString("verified:" + id + ":" + build,null);
        if (expected == null || !file.isFile() || file.length() > MAX) throw new IOException();
        verify(file,expected);
        var info = mContext.getPackageManager().getPackageArchiveInfo(file.getPath(),
                PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_SERVICES);
        var current = EngineRegistry.installed(mContext,id);
        if (!EngineRegistry.valid(info,id) || info.getLongVersionCode() != build
                || (current != null && current.getLongVersionCode() > build)) throw new SecurityException();
        return new EnginePackage(id,info.versionName,build,file);
    }

    static String custom(String address) {
        URI uri = URI.create(address.trim());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || !("https".equals(uri.getScheme())
                || ("http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()))))
            throw new IllegalArgumentException();
        return uri.toASCIIString().replaceAll("/+$","") + "/";
    }

    private List<String> sources() {
        String preferred = EngineRegistry.prefs(mContext).getString("source","");
        ArrayList<String> urls = new ArrayList<>();
        if (!preferred.isEmpty()) urls.add(custom(preferred));
        else if (MIRROR.equals(EngineRegistry.prefs(mContext).getString("last_source",""))) urls.add(MIRROR);
        if (!urls.contains(ORIGIN)) urls.add(ORIGIN);
        if (!urls.contains(MIRROR)) urls.add(MIRROR);
        return urls;
    }

    private static JSONObject signed(byte[] data) throws Exception {
        JSONObject envelope = new JSONObject(new String(data, StandardCharsets.UTF_8));
        byte[] der = Base64.decode(envelope.getString("certificate"),0);
        if (!EngineRegistry.trusted(der)) throw new SecurityException();
        var cert = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
        var check = Signature.getInstance("SHA256withRSA");
        check.initVerify(cert);
        byte[] body = Base64.decode(envelope.getString("payload"),0);
        check.update(body);
        if (!check.verify(Base64.decode(envelope.getString("signature"),0))) throw new SecurityException();
        JSONObject obj = new JSONObject(new String(body, StandardCharsets.UTF_8));
        if (obj.getInt("api") != 1) throw new SecurityException();
        return obj;
    }

    private long copy(InputStream input, OutputStream output, long limit) throws IOException {
        byte[] buf = new byte[65536];
        long length = 0;
        long start = bytes;
        int count;
        while ((count = input.read(buf)) != -1) {
            if (paused || canceled) throw new InterruptedIOException();
            length += count;
            if (length > limit) throw new IOException();
            output.write(buf,0,count);
            bytes = start + length;
        }
        return length;
    }

    private HttpURLConnection open(String path, long offset) throws Exception {
        URL url = new URL(path);
        source = url.getHost();
        for (int i = 0; i < 6; ++i) {
            if (!"https".equals(url.getProtocol()) && !("http".equals(url.getProtocol())
                    && "127.0.0.1".equals(url.getHost()))) throw new SecurityException();
            HttpURLConnection conn = (HttpURLConnection) ChromiumNetworkAdapter.openConnection(url, TRAFFIC);
            conn.setConnectTimeout(6500);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept-Encoding","identity");
            if (offset > 0) conn.setRequestProperty("Range","bytes=" + offset + "-");
            int status = conn.getResponseCode();
            if (status == 200 || status == 206) return conn;
            String redirect = conn.getHeaderField("Location");
            conn.disconnect();
            if (redirect == null || status < 300 || status >= 400) throw new IOException();
            url = new URL(url,redirect);
        }
        throw new IOException();
    }

    static JSONArray parseIndex(byte[] raw) throws Exception {
        var list = signed(raw).getJSONArray("engines");
        for (int i = 0; i < list.length(); i++) {
            var item = list.getJSONObject(i);
            String id = item.getString("id");
            if (!EngineRegistry.IDS.contains(id) || item.getLong("size") < 1 || item.getLong("size") > MAX
                    || !item.getString("file").equals(id + "-" + item.getLong("build") + ".zip")
                    || !item.getString("abi").equals("arm64-v8a") || item.getInt("api") != 1)
                throw new SecurityException();
        }
        return list;
    }

    JSONArray refresh() throws Exception {
        var prefs = EngineRegistry.prefs(mContext);
        String preferred = prefs.getString("source","");
        for (String base : sources()) {
            try {
                HttpURLConnection conn = open(base + "index.json",0);
                var buffer = new ByteArrayOutputStream();
                try (InputStream stream = conn.getInputStream()) {
                    copy(stream, buffer, 65536);
                } finally { conn.disconnect(); }
                var list = parseIndex(buffer.toByteArray());
                if (!preferred.equals(prefs.getString("source",""))) throw new IOException();
                prefs.edit().putString("catalog",buffer.toString("UTF-8")).putString("last_source",base)
                        .putLong("checked", System.currentTimeMillis()).apply();
                return list;
            } catch (Exception badSource) {
                if (canceled) break;
            }
        }
        throw new IOException();
    }

    private static void verify(File file, String expected) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        try (var input = new FileInputStream(file)) {
            byte[] buf = new byte[65536];
            int count;
            while ((count = input.read(buf)) != -1) digest.update(buf,0,count);
        }
        if (!MessageDigest.isEqual(digest.digest(),Base64.decode(expected,0))) throw new SecurityException();
    }

    private void prepare() throws IOException {
        if (!mRoot.isDirectory() && !mRoot.mkdirs()) throw new IOException();
    }

    EnginePackage download(JSONObject item) throws Exception {
        prepare();
        long size = item.getLong("size");
        String filename = item.getString("file");
        File part = new File(mRoot,filename + ".part");
        if (part.length() > size && !part.delete()) throw new IOException();
        if (size * 2 > mRoot.getUsableSpace() + part.length()) throw new java.io.EOFException();
        for (String base : sources()) {
            if (paused || canceled) break;
            try {
                long offset = part.length();
                if (offset != size) {
                    var conn = open(base + filename,offset);
                    try {
                        boolean append = conn.getResponseCode() == 206;
                        if (append && !("bytes " + offset + "-" + (size - 1) + "/" + size)
                                .equals(conn.getHeaderField("Content-Range"))) throw new IOException();
                        bytes = append ? offset : 0;
                        try (InputStream input = conn.getInputStream();
                                var out = new FileOutputStream(part,append)) {
                            copy(input,out,size-bytes);
                        }
                    } finally { conn.disconnect(); }
                }
                if (part.length() != size) throw new IOException();
                verify(part,item.getString("zipHash"));
                EnginePackage result = extract(part,item);
                if (ORIGIN.equals(base) || MIRROR.equals(base))
                    EngineRegistry.prefs(mContext).edit().putString("last_source",base).apply();
                part.delete();
                return result;
            } catch (SecurityException badHash) {
                part.delete();
            } catch (IOException network) {
                if (part.length() >= size || canceled) part.delete();
            }
        }
        if (canceled) part.delete();
        throw new IOException();
    }

    EnginePackage read(Uri uri) throws Exception {
        prepare();
        File temp = File.createTempFile("import-", ".zip",mRoot);
        try {
            try (InputStream stream = mContext.getContentResolver().openInputStream(uri);
                    var out = new FileOutputStream(temp)) {
                if (stream == null) throw new IOException();
                copy(stream,out,MAX);
            }
            return extract(temp,null);
        } finally { temp.delete(); }
    }

    private EnginePackage extract(File zip, JSONObject expected) throws Exception {
        try (ZipFile file = new ZipFile(zip)) {
            var info = file.getEntry("manifest.json");
            var apk = file.getEntry("engine.apk");
            if (file.size() > 256) throw new SecurityException();
            var entries = file.entries();
            int count = 0;
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (name.equals("manifest.json") || name.equals("engine.apk")) ++count;
            }
            if (count != 2) throw new SecurityException();
            if (info == null || apk == null || info.getSize() > 16384 || apk.getSize() < 1
                    || apk.getSize() > MAX) throw new SecurityException();
            var buffer = new ByteArrayOutputStream();
            try (var input = file.getInputStream(info)) { copy(input,buffer,16384); }
            var manifest = signed(buffer.toByteArray());
            String id = manifest.getString("id");
            if (!EngineRegistry.supportsBuild(id,manifest.getLong("build")) || manifest.getInt("minSdk") > Build.VERSION.SDK_INT
                    || !"arm64-v8a".equals(manifest.getString("abi"))
                    || (expected != null && (!id.equals(expected.getString("id"))
                        || manifest.getLong("build") != expected.getLong("build")
                        || !manifest.getString("sha256").equals(expected.getString("sha256")))))
                throw new SecurityException();
            var installed = EngineRegistry.installed(mContext,id);
            if (installed != null && installed.getLongVersionCode() > manifest.getLong("build"))
                throw new SecurityException();
            if (apk.getSize() > mRoot.getUsableSpace()) throw new java.io.EOFException();
            File temp = File.createTempFile("verified-", ".apk",mRoot);
            try {
                try (var input = file.getInputStream(apk); var out = new FileOutputStream(temp)) {
                    copy(input,out,MAX);
                }
                verify(temp,manifest.getString("sha256"));
                var packageInfo = mContext.getPackageManager().getPackageArchiveInfo(temp.getPath(),
                        PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_SERVICES);
                if (!EngineRegistry.valid(packageInfo,id)
                        || packageInfo.getLongVersionCode() != manifest.getLong("build")
                        || !manifest.getString("version").equals(packageInfo.versionName))
                    throw new SecurityException();
                File target = new File(mRoot,id + "-" + packageInfo.getLongVersionCode() + ".apk");
                if (!temp.renameTo(target)) throw new IOException();
                long build = packageInfo.getLongVersionCode();
                EngineRegistry.prefs(mContext).edit()
                        .putString("verified:" + id + ":" + build,manifest.getString("sha256"))
                        .putLong("staged:" + id,build).apply();
                return new EnginePackage(id,packageInfo.versionName,build,target);
            } finally { temp.delete(); }
        }
    }
}

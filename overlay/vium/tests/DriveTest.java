package org.chromium.chrome.browser.local;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.*;

import javax.net.ssl.*;

public class DriveTest {
    static int version;
    static byte[] cloud;
    static int failure;
    static boolean duplicate;
    static boolean unavailable;
    static Runnable beforePatch;

    static class Mock extends HttpsURLConnection {
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        Mock(URL url) {
            super(url);
        }

        public void connect() {}

        public void disconnect() {}

        public boolean usingProxy() {
            return false;
        }

        public Certificate[] getLocalCertificates() {
            return null;
        }

        public Certificate[] getServerCertificates() {
            return null;
        }

        public String getCipherSuite() {
            return null;
        }

        public void setRequestMethod(String method) {
            this.method = method;
        }

        public OutputStream getOutputStream() {
            return out;
        }

        public String getHeaderField(String key) {
            return key.equals("ETag") ? "\"v" + version + "\"" : null;
        }

        public int getResponseCode() {
            assert getRequestProperty("Authorization").equals("Bearer test");
            assert !getInstanceFollowRedirects();
            assert url.getHost().equals("www.googleapis.com");
            if (unavailable && url.getQuery().equals("alt=media")) return 503;
            if (method.equals("PATCH")) {
                if (failure != 0) return failure;
                if (beforePatch != null) {
                    Runnable update = beforePatch;
                    beforePatch = null;
                    update.run();
                }
                if (!getHeaderField("ETag").equals(getRequestProperty("If-Match"))) return 412;
            }
            return 200;
        }

        public InputStream getInputStream() {
            if (url.getPath().equals("/drive/v3/about")) {
                assert url.getQuery().equals("fields=user(emailAddress)");
                return new ByteArrayInputStream(
                        "{\"user\":{\"emailAddress\":\"sync@example.org\"}}".getBytes());
            }
            if (url.getQuery().contains("appDataFolder")) {
                assert getRequestMethod().equals("GET");
                String files =
                        version == 0 ? "[]" : "[{\"id\":\"xyz\",\"version\":\"" + version + "\"}]";
                if (duplicate) files = "[{},{}]";
                return new ByteArrayInputStream(("{\"files\":" + files + "}").getBytes());
            }
            if (url.getQuery().equals("alt=media")) {
                assert url.getPath().equals("/drive/v3/files/xyz");
                return new ByteArrayInputStream(cloud);
            }
            if (version == 0) {
                assert method.equals("POST") && url.getQuery().equals("uploadType=multipart");
                String body = out.toString(StandardCharsets.ISO_8859_1);
                assert body.contains("appDataFolder");
                int start =
                        body.indexOf("application/octet-stream\r\n\r\n")
                                + "application/octet-stream\r\n\r\n".length();
                cloud =
                        body.substring(start, body.lastIndexOf("\r\n--"))
                                .getBytes(StandardCharsets.ISO_8859_1);
            } else {
                assert method.equals("PATCH") && url.getPath().equals("/upload/drive/v3/files/xyz");
                assert getRequestProperty("If-Match").equals(getHeaderField("ETag"));
                cloud = out.toByteArray();
            }
            version++;
            return new ByteArrayInputStream("{}".getBytes());
        }
    }

    static DriveStore authorized() {
        return Objects.requireNonNull(DriveStore.fromGrant("test", List.of(DriveStore.SCOPE)));
    }

    static void installMock() {
        URL.setURLStreamHandlerFactory(
                protocol ->
                        protocol.equals("https")
                                ? new URLStreamHandler() {
                                    protected URLConnection openConnection(URL url) {
                                        return new Mock(url);
                                    }
                                }
                                : null);
    }

    public static void main(String[] args) throws Exception {
        installMock();
        assert DriveStore.SCOPE.equals("https://www.googleapis.com/auth/drive.appdata");
        var granted = List.of(DriveStore.SCOPE);
        assert DriveStore.fromGrant(null, granted) == null;
        assert DriveStore.fromGrant("", granted) == null;
        assert DriveStore.fromGrant("   ", granted) == null;
        assert DriveStore.fromGrant("test", null) == null;
        assert DriveStore.fromGrant("test", List.of()) == null;
        assert DriveStore.fromGrant("test", List.of("https://www.googleapis.com/auth/drive.file"))
                == null;
        assert DriveStore.fromGrant("test", List.of("openid", DriveStore.SCOPE)) != null;
        Vault v = new Vault();
        char[] key = "test1234".toCharArray();
        v.add(new Vault.Item("0", "Title", "https://example.org/", 0, 0));
        DriveStore d = authorized();
        assert d.account().equals("sync@example.org");
        try {
            d.upload(new byte[0]);
            throw new AssertionError("Write without a completed read");
        } catch (SyncEngine.Changed expected) {
            assert version == 0;
        }
        assert d.download() == null;
        d.upload(v.encode(key));
        assert Vault.decode(d.download(), key).items.equals(v.items);
        unavailable = true;
        try {
            d.download();
            throw new AssertionError("Missing download failure");
        } catch (IOException expected) {
            unavailable = false;
        }
        try {
            d.upload(new byte[0]);
            throw new AssertionError("Write after failed read");
        } catch (SyncEngine.Changed expected) {
            assert version == 1;
        }
        assert Vault.decode(d.download(), key).items.equals(v.items);
        DriveStore stale = authorized();
        stale.download();
        v.add(new Vault.Item("1", "New", "https://example.net/", 0, 0));
        d.upload(v.encode(key));
        try {
            stale.upload(new byte[0]);
            throw new AssertionError();
        } catch (IOException expected) {
        }
        assert Vault.decode(d.download(), key).items.equals(v.items);
        for (int code : new int[] {401, 403, 409, 412, 429, 500}) {
            failure = code;
            try {
                d.upload(new byte[64]);
                throw new AssertionError();
            } catch (DriveStore.Unauthorized e) {
                assert code == 401;
            } catch (SyncEngine.Changed e) {
                assert code == 409 || code == 412;
            } catch (IOException e) {
                assert code != 401 && code != 409 && code != 412;
            }
            assert Vault.decode(d.download(), key).items.equals(v.items);
        }
        duplicate = true;
        try {
            d.download();
            throw new AssertionError();
        } catch (IOException expected) {
        }
        System.out.println(
                "PASS: grant validation, failed read protection, Drive account, scoped list,"
                    + " create, authenticated download, conditional update, stale version,"
                    + " duplicate files, 401/403/409/412/429/500");
    }
}

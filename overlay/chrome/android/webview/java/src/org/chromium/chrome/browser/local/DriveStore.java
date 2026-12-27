package org.chromium.chrome.browser.local;

import org.chromium.net.ChromiumNetworkAdapter;
import org.chromium.net.NetworkTrafficAnnotationTag;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import javax.net.ssl.HttpsURLConnection;

final class DriveStore {
    static final String SCOPE = "https://www.googleapis.com/auth/drive.appdata";
    private static final String FILES = "/drive/v3/files";
    private static final String NAME = "Vium-v1.bin";
    private static final NetworkTrafficAnnotationTag TRAFFIC =
            NetworkTrafficAnnotationTag.createComplete("vium_drive_sync", """
                    semantics {
                      sender: "Vium"
                      description: "Merge encrypted browser data in Google Drive."
                      trigger: "User selects Google Drive sync in settings and authorizes a manual or automatic sync."
                      data: "Drive OAuth token, file metadata and encrypted bookmarks or visits."
                      destination: GOOGLE_OWNED_SERVICE
                    }
                    policy {
                      cookies_allowed: NO
                      setting: "Disabled by default. Automatic sync is opt-in in Sync and backup."
                      policy_exception_justification: "Only available by direct user request."
                    }
                    """);
    private final String mToken;
    private Revision mRevision;
    private String mEtag;
    private boolean mReadComplete;

    static final class Unauthorized extends IOException {}

    private record Revision(String id, String version) {}

    private DriveStore(String token) {
        mToken = token;
    }

    static DriveStore fromGrant(String token, List<String> scopes) {
        if (token == null || token.trim().isEmpty() || scopes == null || !scopes.contains(SCOPE)) {
            return null;
        }
        return new DriveStore(token);
    }

    private byte[] request(String path, String type, byte[] payload)
            throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection)
                ChromiumNetworkAdapter.openConnection(new URL("https://www.googleapis.com" + path), TRAFFIC);
        try {
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Authorization", "Bearer " + mToken);
            if (payload != null) {
                connection.setRequestMethod(mRevision == null ? "POST" : "PATCH");
                connection.setRequestProperty("Content-Type", type);
                if (mEtag != null) connection.setRequestProperty("If-Match", mEtag);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(payload.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(payload);
                }
            }
            int status = connection.getResponseCode();
            if (status == 401) throw new Unauthorized();
            if (status == 412 || status == 409) throw new SyncEngine.Changed();
            if (status < 200 || status >= 300) throw new IOException();
            if (path.endsWith("?alt=media")) mEtag = connection.getHeaderField("ETag");
            try (InputStream input = connection.getInputStream()) {
                return Vault.read(input);
            }
        } finally {
            connection.disconnect();
        }
    }

    String account() throws IOException, JSONException {
        JSONObject response = new JSONObject(new String(
                request("/drive/v3/about?fields=user(emailAddress)", null, null),
                StandardCharsets.UTF_8));
        String account = response.getJSONObject("user").getString("emailAddress");
        if (account.isEmpty()) throw new IOException();
        return account;
    }

    private Revision find() throws IOException, JSONException {
        String query = "?spaces=appDataFolder&q=name%3D%27" + NAME
                + "%27%20and%20trashed%3Dfalse&fields=nextPageToken,files(id,version)";
        JSONObject response = new JSONObject(
                new String(request(FILES + query, null, null), StandardCharsets.UTF_8));
        JSONArray files = response.getJSONArray("files");
        if (response.has("nextPageToken") || files.length() > 1) throw new IOException();
        if (files.length() == 0) return null;
        JSONObject file = files.getJSONObject(0);
        String id = file.getString("id");
        if (!id.matches("[a-zA-Z0-9_-]+")) throw new IOException();
        return new Revision(id, file.getString("version"));
    }

    byte[] download() throws IOException, JSONException {
        mReadComplete = false;
        mEtag = null;
        mRevision = find();
        byte[] bytes = mRevision == null ? null
                : request(FILES + "/" + mRevision.id() + "?alt=media", null, null);
        mReadComplete = true;
        return bytes;
    }

    void upload(byte[] payload) throws IOException, JSONException {
        if (!mReadComplete) throw new SyncEngine.Changed();
        mReadComplete = false;
        if (!java.util.Objects.equals(mRevision, find())) throw new SyncEngine.Changed();
        if (mRevision != null) {
            request("/upload" + FILES + "/" + mRevision.id() + "?uploadType=media",
                    "application/octet-stream", payload);
            return;
        }
        String boundary = UUID.randomUUID().toString();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n"
                + "{\"name\":\"" + NAME + "\",\"parents\":[\"appDataFolder\"]}\r\n--"
                + boundary + "\r\nContent-Type: application/octet-stream\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.write(payload);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        request("/upload" + FILES + "?uploadType=multipart",
                "multipart/related; boundary=" + boundary, body.toByteArray());
    }
}

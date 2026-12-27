package org.chromium.components.content_relationship_verification;

import org.chromium.base.Callback;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.components.embedder_support.util.Origin;
import org.chromium.net.ChromiumNetworkAdapter;
import org.chromium.net.NetworkTrafficAnnotationTag;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.CookieHandler;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

@NullMarked
@ServiceImpl(OriginVerifier.LocalVerifier.class)
public final class LocalDigitalAssetLinksVerifier implements OriginVerifier.LocalVerifier {
    private static final int MAX_STATEMENT_BYTES = 1024 * 1024;
    private static final int TIMEOUT_MS = 10000;
    private static final NetworkTrafficAnnotationTag TRAFFIC_ANNOTATION =
            NetworkTrafficAnnotationTag.createComplete("vium_digital_asset_links", """
                    semantics {
                      sender: "Digital Asset Links verifier"
                      description: "Checks a website's public Android application association statements."
                      trigger: "An Android application requests verification of its claimed website origin."
                      data: "The claimed website origin."
                      destination: WEBSITE
                    }
                    policy {
                      cookies_allowed: NO
                      setting: "Origin verification is needed when a native app requests a trusted relationship."
                      policy_exception_justification: "The verification retrieves public association statements without profile data."
                    }
                    """);

    @Override
    public void verify(Origin origin, String packageName, List<String> fingerprints, String relation,
            Callback<Integer> callback) {
        var signatures = List.copyOf(fingerprints);
        PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
            int result = fetch(origin, packageName, signatures, relation);
            PostTask.postTask(TaskTraits.UI_DEFAULT, callback.bind(result));
        });
    }

    private static @RelationshipCheckResult int fetch(Origin origin, String packageName,
            List<String> fingerprints, String relation) {
        var uri = origin.uri();
        if (fingerprints.isEmpty() || packageName.isEmpty() || uri.getHost() == null
                || uri.getUserInfo() != null || CookieHandler.getDefault() != null
                || !("https".equals(uri.getScheme()) || ("http".equals(uri.getScheme())
                    && "localhost".equalsIgnoreCase(uri.getHost())))) return RelationshipCheckResult.FAILURE;
        var target = uri.buildUpon().encodedPath("/.well-known/assetlinks.json").clearQuery().fragment(null).build();
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) ChromiumNetworkAdapter.openConnection(new URL(target.toString()), TRAFFIC_ANNOTATION);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/json");
            int status = connection.getResponseCode();
            if (status == 502 || status == 503 || status == 504) return RelationshipCheckResult.NO_CONNECTION;
            if (status != 200 || connection.getContentLengthLong() > MAX_STATEMENT_BYTES) return RelationshipCheckResult.FAILURE;
            String type = connection.getContentType();
            if (type == null || !"application/json".equals(type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT))) {
                return RelationshipCheckResult.FAILURE;
            }
            try (var input = connection.getInputStream(); var output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (output.size() + count > MAX_STATEMENT_BYTES) return RelationshipCheckResult.FAILURE;
                    output.write(buffer, 0, count);
                }
                var statements = new JSONArray(output.toString(StandardCharsets.UTF_8.name()));
                for (int i = 0; i < statements.length(); i++) {
                    var statement = statements.optJSONObject(i);
                    if (statement == null) continue;
                    var relations = statement.optJSONArray("relation");
                    var association = statement.optJSONObject("target");
                    if (relations == null || association == null || !packageName.equals(association.optString("package_name"))
                            || !"android_app".equals(association.optString("namespace"))) continue;
                    boolean matchesRelation = false;
                    for (int j = 0; j < relations.length(); j++) {
                        if (relation.equals(relations.opt(j))) matchesRelation = true;
                    }
                    if (!matchesRelation) continue;
                    var claimed = association.optJSONArray("sha256_cert_fingerprints");
                    if (claimed == null) continue;
                    var actual = new HashSet<String>();
                    for (int j = 0; j < claimed.length(); j++) {
                        if (claimed.opt(j) instanceof String signature) actual.add(signature);
                    }
                    if (actual.containsAll(fingerprints)) return RelationshipCheckResult.SUCCESS;
                }
            }
        } catch (SocketTimeoutException | UnknownHostException | SocketException unavailable) {
            return RelationshipCheckResult.NO_CONNECTION;
        } catch (IOException | JSONException | RuntimeException invalid) {
            return RelationshipCheckResult.FAILURE;
        } finally {
            if (connection != null) connection.disconnect();
        }
        return RelationshipCheckResult.FAILURE;
    }
}

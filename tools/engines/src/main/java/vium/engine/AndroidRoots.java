package vium.engine;

import android.content.Context;
import android.util.Base64;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

final class AndroidRoots {
    private AndroidRoots() {}

    static String export(Context context) {
        File directory = context.getNoBackupFilesDir();
        File target = new File(directory,"authorities.pem");
        File pending = null;
        try {
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init((KeyStore)null);
            pending = File.createTempFile("roots-",".pem",directory);
            int count = 0;
            try (var output = new FileOutputStream(pending)) {
                for (var manager : factory.getTrustManagers()) {
                    if (!(manager instanceof X509TrustManager trust)) continue;
                    for (var issuer : trust.getAcceptedIssuers()) {
                        output.write("-----BEGIN CERTIFICATE-----\n".getBytes(StandardCharsets.US_ASCII));
                        output.write(Base64.encode(issuer.getEncoded(),Base64.DEFAULT));
                        output.write("-----END CERTIFICATE-----\n".getBytes(StandardCharsets.US_ASCII));
                        count++;
                    }
                }
            }
            if (count == 0 || !pending.renameTo(target)) throw new IOException("No trust store");
            return target.getAbsolutePath();
        } catch (GeneralSecurityException | IOException | RuntimeException failure) {
            android.util.Log.w("ViumEngine","Android trust store unavailable",failure);
            return "";
        } finally {
            if (pending != null) pending.delete();
        }
    }
}

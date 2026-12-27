package org.chromium.chrome.browser.local;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.chromium.base.ContextUtils;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.profiles.Profile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class SyncState {
    record Config(String collection, String uri, String account, SyncEngine.Options options, java.nio.CharBuffer password) {
        char[] secret() { return password.array(); }

        boolean drive() {
            return uri.isEmpty();
        }
    }

    private static final int ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private final SharedPreferences mPrefs = ContextUtils.getAppSharedPreferences();
    private final Context mContext = ContextUtils.getApplicationContext();
    private final String mName;

    SyncState(Profile profile) {
        mName = "vium.sync." + SyncEngine.digest(LocalFeed.key(profile)
                .getBytes(StandardCharsets.UTF_8)).replace('/', '_');
    }

    boolean enabled() {
        return mPrefs.getBoolean(mName, false);
    }

    boolean background() {
        return enabled() && mPrefs.getBoolean(mName + ".background", false)
                && status() != R.string.vium_sync_review;
    }

    boolean drive() {
        return mPrefs.getBoolean(mName + ".drive", false);
    }

    long last() {
        return mPrefs.getLong(mName + ".last", 0);
    }

    int status() {
        int value = mPrefs.getInt(mName + ".status", 0);
        if (value == 0) return 0;
        return value == 2 ? R.string.vium_auto_error : R.string.vium_sync_review;
    }

    void status(int status) {
        mPrefs.edit().putInt(mName + ".status", status == R.string.vium_sync_review ? 1 : 2).apply();
    }

    void success() {
        mPrefs.edit().remove(mName + ".status").putLong(mName + ".last", System.currentTimeMillis()).apply();
    }

    private SecretKey key(boolean create) throws Exception {
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        SecretKey key = (SecretKey) keys.getKey(mName, null);
        if (key != null) return key;
        if (!create) throw new IOException();
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(mName,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    private AtomicFile file(String id) {
        return new AtomicFile(new File(mContext.getNoBackupFilesDir(), mName + "." + id));
    }

    private DataInputStream open(String id) throws Exception {
        byte[] sealed = file(id).readFully();
        if (sealed.length < 28 || sealed.length > 10000000) throw new IOException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, sealed, 0, 12));
        cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        return new DataInputStream(new ByteArrayInputStream(cipher.doFinal(sealed, 12, sealed.length - 12)));
    }

    private void save(String id, byte[] data) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
        AtomicFile file = file(id);
        FileOutputStream out = file.startWrite();
        try {
            out.write(cipher.getIV());
            out.write(cipher.doFinal(data));
            file.finishWrite(out);
        } catch (Exception e) {
            file.failWrite(out);
            throw e;
        } finally {
            Arrays.fill(data, (byte) 0);
        }
    }

    private static void keys(DataInputStream input, Set<String> result) throws IOException {
        int size = input.readInt();
        if (size < 0 || size > Vault.MAX_ITEMS * 3) throw new IOException();
        for (int i = 0; i < size; i++) result.add(input.readUTF());
    }

    SyncEngine.Baseline load(String id) throws Exception {
        SyncEngine.Baseline base = new SyncEngine.Baseline();
        if (id.isEmpty() || !file(id).getBaseFile().exists()) return base;
        try (DataInputStream input = open(id)) {
            base.revision = input.readLong();
            base.digest = input.readUTF();
            keys(input, base.bookmarks);
            keys(input, base.visits);
        }
        return base;
    }

    void remember(String id, SyncEngine.Baseline base) throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(data);
        out.writeLong(base.revision);
        out.writeUTF(base.digest);
        for (var keys : java.util.List.of(base.bookmarks, base.visits)) {
            out.writeInt(keys.size());
            for (String key : keys) out.writeUTF(key);
        }
        save(id, data.toByteArray());
    }

    Config config() throws Exception {
        try (DataInputStream in = open("auto")) {
            String collection = in.readUTF();
            String uri = in.readUTF();
            String account = in.readUTF();
            var options = new SyncEngine.Options(in.readBoolean(), in.readBoolean(), in.readBoolean(), true);
            int size = in.readInt();
            if (size < 8 || size > 65535) throw new IOException();
            char[] secret = new char[size];
            for (int i = 0; i < size; i++) secret[i] = in.readChar();
            return new Config(collection, uri, account, options, java.nio.CharBuffer.wrap(secret));
        }
    }

    private void release(String keep) {
        if (!enabled()) return;
        try {
            Config old = config();
            Arrays.fill(old.secret(), '\0');
            if (!old.drive() && !old.uri().equals(keep)) {
                mContext.getContentResolver().releasePersistableUriPermission(Uri.parse(old.uri()), ACCESS);
            }
        } catch (Exception ignored) {
        }
    }

    void disable() {
        release("");
        mPrefs.edit().remove(mName).remove(mName + ".drive").remove(mName + ".status")
                .remove(mName + ".background").remove(mName + ".last").apply();
        file("auto").delete();
    }

    void configure(Config config) throws Exception {
        if (!config.options().automatic()) {
            if (enabled()) {
                Config old = config();
                Arrays.fill(old.secret(), '\0');
                if (old.collection().equals(config.collection()) && old.uri().equals(config.uri())
                        && old.account().equals(config.account())) disable();
            }
            return;
        }
        if (!config.drive()) {
            mContext.getContentResolver().takePersistableUriPermission(Uri.parse(config.uri()), ACCESS);
        }
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(data);
        out.writeUTF(config.collection());
        out.writeUTF(config.uri());
        out.writeUTF(config.account());
        out.writeBoolean(config.options().bookmarks());
        out.writeBoolean(config.options().history());
        out.writeBoolean(config.options().deletions());
        out.writeInt(config.secret().length);
        for (char c : config.secret()) out.writeChar(c);
        release(config.uri());
        save("auto", data.toByteArray());
        mPrefs.edit().putBoolean(mName, true).putBoolean(mName + ".drive", config.drive())
                .putBoolean(mName + ".background", true).apply();
        success();
    }
}

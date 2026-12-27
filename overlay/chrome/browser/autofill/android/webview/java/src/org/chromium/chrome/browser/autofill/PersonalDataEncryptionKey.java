package org.chromium.chrome.browser.autofill;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import android.util.Base64;

import org.jni_zero.CalledByNative;
import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;

import org.chromium.base.Log;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

@JNINamespace("vium")
@NullMarked
final class PersonalDataEncryptionKey {
    private static final String TAG = "PersonalDataKey";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String CIPHER = "AES/GCM/NoPadding";
    private static final int FILE_FORMAT = 0x56494b31;
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private PersonalDataEncryptionKey() {}

    @CalledByNative
    private static @JniType("std::vector<uint8_t>") byte[] loadOrCreateKey(
            @JniType("std::string") String profilePath, boolean forPasswords) {
        String keyFilename = forPasswords ? "Password Key" : "Autofill Key";
        String databaseFilename = forPasswords ? "Login Data" : "Web Data";
        String aliasPrefix = forPasswords ? "vium-password-" : "vium-autofill-";
        try {
            File directory = new File(profilePath).getCanonicalFile();
            if (!directory.isDirectory() && !directory.mkdirs()) {
                throw new IOException("Profile directory is unavailable");
            }
            var file = new AtomicFile(new File(directory, keyFilename));
            String alias = aliasPrefix + Base64.encodeToString(
                    MessageDigest.getInstance("SHA-256")
                            .digest(directory.getPath().getBytes(StandardCharsets.UTF_8)),
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            var keyStore = KeyStore.getInstance(KEYSTORE);
            keyStore.load(null);
            @Nullable SecretKey wrapper = getWrappingKey(keyStore, alias);
            try {
                return readKey(file, alias, wrapper);
            } catch (FileNotFoundException missing) {
                if (file.getBaseFile().exists()
                        || new File(directory, databaseFilename).exists()
                        || new File(directory, databaseFilename + "-wal").exists()
                        || new File(directory, databaseFilename + "-journal").exists()) {
                    throw new IOException("Existing personal data key is unavailable", missing);
                }
            }
            if (wrapper == null) wrapper = createWrappingKey(alias);
            return createKey(file, alias, wrapper);
        } catch (GeneralSecurityException | IOException | RuntimeException failure) {
            Log.e(TAG, "Could not load the personal data encryption key", failure);
            return new byte[0];
        }
    }

    private static @Nullable SecretKey getWrappingKey(KeyStore keyStore, String alias)
            throws GeneralSecurityException {
        var key = keyStore.getKey(alias, null);
        if (key == null) return null;
        if (!(key instanceof SecretKey secretKey)) {
            throw new GeneralSecurityException("Unexpected wrapping key type");
        }
        return secretKey;
    }

    private static SecretKey createWrappingKey(String alias) throws GeneralSecurityException {
        var generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(
                        alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(KEY_BYTES * Byte.SIZE)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    private static byte[] readKey(AtomicFile file, String alias, @Nullable SecretKey wrapper)
            throws IOException, GeneralSecurityException {
        byte[] iv = new byte[IV_BYTES];
        byte[] encrypted = new byte[KEY_BYTES + TAG_BITS / Byte.SIZE];
        try (var input = new DataInputStream(file.openRead())) {
            if (input.readInt() != FILE_FORMAT) throw new IOException("Unknown key format");
            input.readFully(iv);
            input.readFully(encrypted);
            if (input.read() != -1) throw new IOException("Invalid key file size");
        }
        if (wrapper == null) throw new GeneralSecurityException("Wrapping key is unavailable");
        var cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.DECRYPT_MODE, wrapper, new GCMParameterSpec(TAG_BITS, iv));
        cipher.updateAAD(alias.getBytes(StandardCharsets.UTF_8));
        byte[] key = cipher.doFinal(encrypted);
        if (key.length != KEY_BYTES) {
            Arrays.fill(key, (byte) 0);
            throw new GeneralSecurityException("Incorrect personal data key size");
        }
        return key;
    }

    private static byte[] createKey(AtomicFile file, String alias, SecretKey wrapper)
            throws IOException, GeneralSecurityException {
        byte[] key = new byte[KEY_BYTES];
        new SecureRandom().nextBytes(key);
        try {
            var cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.ENCRYPT_MODE, wrapper);
            cipher.updateAAD(alias.getBytes(StandardCharsets.UTF_8));
            byte[] iv = cipher.getIV();
            byte[] encrypted = cipher.doFinal(key);
            if (iv.length != IV_BYTES || encrypted.length != KEY_BYTES + TAG_BITS / Byte.SIZE) {
                throw new GeneralSecurityException("Unexpected wrapping parameters");
            }
            var output = file.startWrite();
            try {
                var data = new DataOutputStream(output);
                data.writeInt(FILE_FORMAT);
                data.write(iv);
                data.write(encrypted);
                data.flush();
                file.finishWrite(output);
            } catch (IOException | RuntimeException failure) {
                file.failWrite(output);
                throw failure;
            }
            byte[] persisted = readKey(file, alias, wrapper);
            if (!MessageDigest.isEqual(persisted, key)) {
                Arrays.fill(persisted, (byte) 0);
                throw new GeneralSecurityException("Persisted personal data key differs");
            }
            return persisted;
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }
}

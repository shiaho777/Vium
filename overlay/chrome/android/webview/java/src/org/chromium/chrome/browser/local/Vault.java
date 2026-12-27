package org.chromium.chrome.browser.local;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

final class Vault {
    static final int MAX_ITEMS = 50000;
    private static final int LIMIT = 16 * 1024 * 1024;
    private static final int VERSION = 0x56495501;

    record Item(String parent, String title, String url, int occurrence, long time) {
        boolean visit() {
            return parent.isEmpty();
        }

        void write(DataOutputStream out, boolean identity) throws IOException {
            out.writeUTF(parent);
            out.writeUTF(identity && visit() ? "" : title);
            out.writeUTF(url);
            out.writeInt(occurrence);
            out.writeLong(time);
        }

        String key() {
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                write(new DataOutputStream(out), true);
                return Base64.getUrlEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-256").digest(out.toByteArray()));
            } catch (IOException | GeneralSecurityException e) {
                throw new IllegalArgumentException(e);
            }
        }
    }

    final Map<String, Item> items = new LinkedHashMap<>();
    int visits;
    String collection = "";
    long revision;
    final java.util.Set<String> deleted = new java.util.LinkedHashSet<>();

    int bookmarks() {
        return items.size() - visits;
    }

    String add(Item item) {
        String key = item.key();
        if (items.putIfAbsent(key, item) == null && item.visit()) visits++;
        if (items.size() > MAX_ITEMS) throw new IllegalArgumentException();
        return key;
    }

    Vault missingFrom(Vault other, boolean bookmarks, boolean history) {
        Vault result = new Vault();
        items.forEach((key, item) -> {
            if ((item.visit() ? history : bookmarks) && !other.items.containsKey(key)) {
                result.add(item);
            }
        });
        return result;
    }

    static byte[] read(InputStream input) throws IOException {
        if (input == null) throw new IOException();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int n; (n = input.read(buffer)) != -1; ) {
            if (out.size() + n > LIMIT) throw new IOException();
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static Cipher cipher(int mode, char[] password, byte[] salt, byte[] iv)
            throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, 600000, 256);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            return cipher;
        } finally {
            spec.clearPassword();
        }
    }

    byte[] encode(char[] password) throws IOException, GeneralSecurityException {
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        DataOutputStream body = new DataOutputStream(plain);
        if (!collection.isEmpty()) {
            if (deleted.size() > MAX_ITEMS * 2) throw new IOException();
            body.writeInt(-2);
            body.writeUTF(collection);
            body.writeLong(revision);
            body.writeInt(deleted.size());
            for (String key : deleted) body.writeUTF(key);
        }
        body.writeInt(items.size());
        for (Item item : items.values()) {
            item.write(body, false);
            if (plain.size() > LIMIT - 48) throw new IOException();
        }
        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[16];
        byte[] iv = new byte[12];
        random.nextBytes(salt);
        random.nextBytes(iv);
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        new DataOutputStream(file).writeInt(VERSION);
        file.write(salt);
        file.write(iv);
        file.write(cipher(Cipher.ENCRYPT_MODE, password, salt, iv).doFinal(plain.toByteArray()));
        return file.toByteArray();
    }

    static Vault decode(byte[] file, char[] password) throws IOException, GeneralSecurityException {
        if (file.length < 52 || file.length > LIMIT) throw new IOException();
        DataInputStream header = new DataInputStream(new ByteArrayInputStream(file));
        if (header.readInt() != VERSION) throw new IOException();
        byte[] salt = new byte[16];
        byte[] iv = new byte[12];
        header.readFully(salt);
        header.readFully(iv);
        byte[] plain = cipher(Cipher.DECRYPT_MODE, password, salt, iv)
                .doFinal(file, 32, file.length - 32);
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(plain));
        Vault result = new Vault();
        int size = in.readInt();
        if (size == -2) {
            result.collection = in.readUTF();
            result.revision = in.readLong();
            int count = in.readInt();
            if (!result.collection.matches("[a-f0-9-]{36}") || result.revision < 1
                    || count < 0 || count > MAX_ITEMS * 2) throw new IOException();
            for (int i = 0; i < count; i++) {
                String key = in.readUTF();
                if (key.length() != 44 || !result.deleted.add(key)) throw new IOException();
            }
            size = in.readInt();
        }
        if (size < 0 || size > MAX_ITEMS) throw new IOException();
        for (int i = 0; i < size; i++) {
            Item item = new Item(in.readUTF(), in.readUTF(), in.readUTF(), in.readInt(), in.readLong());
            if (item.visit()) {
                if (item.time < 11644473600000000L || item.time > 11644473600000000L
                        + (System.currentTimeMillis() + 86400000L) * 1000L
                        || item.url.isEmpty() || item.occurrence != 0) throw new IOException();
            } else {
                Item folder = result.items.get(item.parent);
                if (item.time != 0 || item.occurrence < 0
                        || (!item.parent.matches("[012]") && (folder == null
                                || folder.visit() || !folder.url.isEmpty()))) throw new IOException();
            }
            if (result.deleted.contains(result.add(item))) throw new IOException();
        }
        if (in.available() != 0 || result.items.size() != size) throw new IOException();
        return result;
    }
}

package org.chromium.chrome.browser.local;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;

public final class VaultTest {
    private static void reject(byte[] bytes, char[] password) {
        try {
            Vault.decode(bytes, password);
            throw new AssertionError();
        } catch (IOException | GeneralSecurityException expected) {
        }
    }

    public static void main(String[] args) throws Exception {
        char[] password = "测试密码 Vium".toCharArray();
        Vault phone = new Vault();
        String first = phone.add(new Vault.Item("0", "阅读", "", 0, 0));
        String second = phone.add(new Vault.Item("0", "阅读", "", 1, 0));
        String url = "https://example.org/article";
        phone.add(new Vault.Item(first, "文章", url, 0, 0));
        phone.add(new Vault.Item(first, "文章", url, 1, 0));
        phone.add(new Vault.Item(second, "文章", url, 0, 0));
        long time = 13400000000000000L;
        phone.add(new Vault.Item("", "文章", url, 0, time));
        phone.add(new Vault.Item("", "更新", url, 0, time));
        phone.add(new Vault.Item("", "文章", url, 0, time + 100));
        byte[] file = phone.encode(password);
        if (Arrays.equals(file, phone.encode(password))) throw new AssertionError();
        Vault cloud = Vault.decode(file, password);
        if (!phone.items.equals(cloud.items) || cloud.bookmarks() != 5 || cloud.visits != 2) {
            throw new AssertionError();
        }
        Vault tablet = new Vault();
        tablet.add(new Vault.Item("1", "其他", "https://example.net/", 0, 0));
        cloud.missingFrom(tablet, true, false).items.values().forEach(tablet::add);
        if (tablet.visits != 0 || tablet.bookmarks() != 6) throw new AssertionError();
        tablet.missingFrom(cloud, true, false).items.values().forEach(cloud::add);
        if (cloud.visits != 2 || cloud.bookmarks() != 6) throw new AssertionError();
        cloud.missingFrom(tablet, false, true).items.values().forEach(tablet::add);
        if (!cloud.items.equals(tablet.items)
                || !cloud.missingFrom(tablet, true, true).items.isEmpty()) throw new AssertionError();
        reject(file, "incorrect".toCharArray());
        reject(Arrays.copyOf(file, 9), password);
        file[file.length - 1] ^= 1;
        reject(file, password);
        System.out.println("PASS: encrypted roundtrip, sibling order, visit identity, selection, merge, repeat, rejection");
    }
}

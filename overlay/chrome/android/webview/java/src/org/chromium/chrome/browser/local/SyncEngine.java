package org.chromium.chrome.browser.local;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class SyncEngine {
    static final class Changed extends IOException {}

    record Options(boolean bookmarks, boolean history, boolean deletions, boolean automatic) {
        boolean includes(Vault.Item item) {
            return item.visit() ? history : bookmarks;
        }
    }

    static final class Baseline {
        long revision;
        String digest = "";
        final Set<String> bookmarks = new HashSet<>();
        final Set<String> visits = new HashSet<>();

        boolean contains(String key, Vault.Item item) {
            return (item.visit() ? visits : bookmarks).contains(key);
        }
    }

    static String digest(byte[] bytes) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    final Vault merged = new Vault();
    final Vault incoming;
    final Vault outgoing;
    final Vault removeHere;
    final Vault removeThere;
    final Baseline next = new Baseline();
    int conflicts;
    int untracked;
    final boolean changed;

    SyncEngine(Vault local, Vault remote, Baseline base, Options options, boolean revive) {
        merged.collection = remote.collection.isEmpty() ? UUID.randomUUID().toString() : remote.collection;
        merged.deleted.addAll(remote.deleted);
        Map<String, String> titles = new HashMap<>();
        for (var entry : remote.items.entrySet()) {
            var item = entry.getValue();
            String key = entry.getKey();
            if (options.includes(item) && options.deletions() && base.contains(key, item)
                    && !local.items.containsKey(key)) {
                merged.deleted.add(key);
            } else {
                retain(remote, key);
                if (!item.visit() && !item.url().isEmpty()) {
                    titles.put(item.parent() + "|" + item.url(), item.title());
                }
            }
        }
        for (var entry : local.items.entrySet()) {
            String key = entry.getKey();
            var item = entry.getValue();
            if (!options.includes(item) || merged.items.containsKey(key)) continue;
            if (remote.deleted.contains(key)) {
                boolean tracked = base.contains(key, item);
                if (options.deletions() && tracked) continue;
                untracked++;
                if (!tracked) conflicts++;
                if (!revive) continue;
            }
            String other = titles.get(item.parent() + "|" + item.url());
            if (other != null && !other.equals(item.title())) conflicts++;
            retain(local, key);
        }
        incoming = merged.missingFrom(local, options.bookmarks(), options.history());
        outgoing = merged.missingFrom(remote, options.bookmarks(), options.history());
        removeThere = remote.missingFrom(merged, options.bookmarks(), options.history());
        removeHere = new Vault();
        if (options.deletions()) {
            local.items.forEach((key, item) -> {
                if (options.includes(item) && base.contains(key, item)
                        && merged.deleted.contains(key)) removeHere.add(item);
            });
        }
        changed = remote.collection.isEmpty() || !outgoing.items.isEmpty() || !removeThere.items.isEmpty();
        merged.revision = changed ? Math.addExact(remote.revision, 1) : remote.revision;
        next.revision = merged.revision;
        if (!options.bookmarks()) next.bookmarks.addAll(base.bookmarks);
        if (!options.history()) next.visits.addAll(base.visits);
        merged.items.forEach((key, item) -> {
            if (options.includes(item)) (item.visit() ? next.visits : next.bookmarks).add(key);
        });
        if (!options.deletions()) {
            for (String key : merged.deleted) {
                if (base.bookmarks.contains(key) && local.items.containsKey(key)) next.bookmarks.add(key);
                if (base.visits.contains(key) && local.items.containsKey(key)) next.visits.add(key);
            }
        }
    }

    private void retain(Vault source, String key) {
        java.util.ArrayDeque<String> ancestors = new java.util.ArrayDeque<>();
        while (source.items.containsKey(key) && !merged.items.containsKey(key)) {
            if (ancestors.size() > 128) throw new IllegalArgumentException();
            ancestors.push(key);
            key = source.items.get(key).parent();
        }
        while (!ancestors.isEmpty()) {
            String id = ancestors.pop();
            if (merged.deleted.remove(id)) conflicts++;
            merged.add(source.items.get(id));
        }
    }

    boolean needsReview() {
        return conflicts > 0 || removeHere.items.size() + removeThere.items.size() > 20;
    }

    static void checkRevision(Baseline base, Vault remote, byte[] original) throws Changed {
        if (remote.revision < base.revision || (base.revision > 0 && remote.revision == base.revision
                && !base.digest.equals(digest(original)))) throw new Changed();
    }
}

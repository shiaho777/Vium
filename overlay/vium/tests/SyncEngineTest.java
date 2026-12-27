package org.chromium.chrome.browser.local;

import java.util.Arrays;

public final class SyncEngineTest {
    private static final SyncEngine.Options ALL = new SyncEngine.Options(true, true, true, true);
    private static final Vault.Item SITE = new Vault.Item("0", "Original", "https://example.net/", 0, 0);
    private static final Vault.Item VISIT = new Vault.Item("", "First", SITE.url(), 0, 13400000000000000L);
    private static final Vault.Item SECOND = new Vault.Item("", "Second", SITE.url(), 0, VISIT.time() + 1);

    private static Vault data(Vault.Item... items) {
        Vault v = new Vault();
        Arrays.stream(items).forEach(v::add);
        return v;
    }

    private static void check(boolean assertion) {
        if (!assertion) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        var blank = new SyncEngine.Baseline();
        var first = new SyncEngine(data(SITE, VISIT, SECOND), data(), blank, ALL, false);
        var phone = new SyncEngine(data(), first.merged, blank, ALL, false);
        check(phone.removeThere.items.isEmpty() && phone.incoming.items.size() == 3);
        var delete = new SyncEngine(data(SECOND), first.merged, first.next, ALL, false);
        check(delete.removeThere.items.size() == 2 && delete.merged.items.containsKey(SECOND.key()));
        char[] password = "SyncTest99".toCharArray();
        byte[] bytes = delete.merged.encode(password);
        Vault remote = Vault.decode(bytes, password);
        var apply = new SyncEngine(phone.merged, remote, phone.next, ALL, false);
        check(apply.removeHere.bookmarks() == 1 && apply.removeHere.visits == 1);
        check(!apply.changed && !apply.removeHere.items.containsKey(SECOND.key()));
        var again = new SyncEngine(data(SECOND), remote, apply.next, ALL, false);
        check(!again.changed && again.incoming.items.isEmpty() && again.removeHere.items.isEmpty());
        var stale = new SyncEngine(data(SITE), remote, blank, ALL, false);
        check(stale.needsReview() && stale.removeHere.items.isEmpty() && stale.outgoing.items.isEmpty());
        var restore = new SyncEngine(data(SITE), remote, blank, ALL, true);
        check(restore.outgoing.bookmarks() == 1 && !restore.merged.deleted.contains(SITE.key()));
        var filtered = new SyncEngine(data(), first.merged, phone.next,
                new SyncEngine.Options(true, false, true, false), false);
        check(filtered.merged.visits == 2 && filtered.next.visits.size() == 2);
        var optedOut = new SyncEngine(phone.merged, remote, phone.next,
                new SyncEngine.Options(true, true, false, false), false);
        check(optedOut.removeHere.items.isEmpty() && optedOut.outgoing.items.isEmpty());
        check(!optedOut.needsReview() && optedOut.untracked == 2);
        var addition = new Vault.Item("0", "Added while offline", "https://example.net/new", 0, 0);
        var localOnly = data(SITE, VISIT, SECOND, addition);
        var subsequent = new SyncEngine(localOnly, remote, optedOut.next,
                new SyncEngine.Options(true, true, false, true), false);
        check(!subsequent.needsReview() && subsequent.removeHere.items.isEmpty());
        check(subsequent.outgoing.items.size() == 1 && subsequent.outgoing.items.containsKey(addition.key()));
        check(subsequent.merged.deleted.containsAll(remote.deleted));
        var optBackIn = new SyncEngine(localOnly, subsequent.merged, subsequent.next, ALL, false);
        check(optBackIn.removeHere.bookmarks() == 1 && optBackIn.removeHere.visits == 1);
        check(optBackIn.removeHere.items.containsKey(SITE.key()) && optBackIn.removeHere.items.containsKey(VISIT.key()));
        var edited = new Vault.Item("0", "Changed before receiving deletion", SITE.url(), 0, 0);
        var deleteVsEdit = new SyncEngine(data(edited, SECOND), remote, phone.next, ALL, false);
        check(deleteVsEdit.merged.items.containsKey(edited.key()) && deleteVsEdit.removeHere.items.isEmpty());
        check(!deleteVsEdit.merged.items.containsKey(SITE.key()) && deleteVsEdit.merged.deleted.contains(SITE.key()));
        Vault.Item a = new Vault.Item("0", "Phone", SITE.url(), 0, 0);
        Vault.Item b = new Vault.Item("0", "Tablet", SITE.url(), 0, 0);
        var editA = new SyncEngine(data(a), first.merged, first.next, ALL, false);
        var editB = new SyncEngine(data(b), editA.merged, phone.next, ALL, false);
        check(editB.needsReview() && editB.merged.bookmarks() == 2);
        var folder = new Vault.Item("0", "Group", "", 0, 0);
        var child = new Vault.Item(folder.key(), "New", SITE.url(), 0, 0);
        var root = new SyncEngine(data(folder), data(), blank, ALL, false);
        var fromTablet = new SyncEngine(data(folder, child), root.merged, root.next, ALL, false);
        var keep = new SyncEngine(data(), fromTablet.merged, root.next, ALL, false);
        check(keep.needsReview() && keep.merged.bookmarks() == 2 && keep.removeThere.items.isEmpty());
        var erased = new SyncEngine(data(), root.merged, root.next, ALL, false);
        var recover = new SyncEngine(data(folder, child), erased.merged, root.next, ALL, false);
        check(recover.merged.bookmarks() == 2 && recover.removeHere.items.isEmpty());
        Vault large = new Vault();
        for (int i = 0; i <= 20; i++) {
            large.add(new Vault.Item("", "Visit", SITE.url(), 0, VISIT.time() + i));
        }
        var many = new SyncEngine(large, data(), blank, ALL, false);
        var clear = new SyncEngine(data(), many.merged, many.next, ALL, false);
        check(clear.needsReview() && clear.removeThere.visits == 21);
        var staleDevice = new SyncEngine(large, clear.merged, many.next, ALL, false);
        check(staleDevice.needsReview() && staleDevice.removeHere.visits == 21);
        var keepLocal = new SyncEngine(data(SITE), remote, blank, ALL, false);
        var restoreLocal = new SyncEngine(data(SITE, SECOND), keepLocal.merged,
                keepLocal.next, ALL, true);
        check(restoreLocal.merged.items.containsKey(SITE.key()));
        var sameAgain = new SyncEngine(data(SITE, SECOND), restoreLocal.merged,
                restoreLocal.next, ALL, false);
        check(sameAgain.removeHere.items.isEmpty() && !sameAgain.changed);
        delete.next.digest = SyncEngine.digest(bytes);
        SyncEngine.checkRevision(delete.next, remote, bytes);
        try {
            SyncEngine.checkRevision(delete.next, first.merged, bytes);
            throw new AssertionError();
        } catch (SyncEngine.Changed expected) {
        }
        bytes[55] ^= 2;
        try {
            SyncEngine.checkRevision(delete.next, remote, bytes);
            throw new AssertionError();
        } catch (SyncEngine.Changed expected) {
        }
        System.out.println("PASS first sync, exact deletes, repeat, opt-out, scope, stale device, restore, competing edits, folder races, bulk deletion review, explicit restoration, rollback, divergent version");
    }
}

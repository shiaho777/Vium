package org.chromium.chrome.browser.local;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

public final class DrivePairTest {
    private static final char[] PASSWORD = "two-local-profiles".toCharArray();
    private static final SyncEngine.Options ALL = new SyncEngine.Options(true, true, true, true);

    private static Vault.Item bookmark(String name, String path) {
        return new Vault.Item("0", name, "https://example.org/" + path, 0, 0);
    }

    private static Vault.Item visit(long time) {
        return new Vault.Item("", "Visits", "https://example.org/shared", 0, time);
    }

    private static final class Device {
        final Map<String, Vault.Item> local = new LinkedHashMap<>();
        SyncEngine.Baseline baseline = new SyncEngine.Baseline();

        void add(Vault.Item... items) {
            for (var item : items) local.put(item.key(), item);
        }

        void delete(Vault.Item... items) {
            for (var item : items) {
                if (local.remove(item.key()) == null) throw new AssertionError(item.title());
            }
        }

        SyncEngine sync(boolean approve) throws Exception {
            DriveStore drive = DriveTest.authorized();
            byte[] before = drive.download();
            Vault remote = before == null ? new Vault() : Vault.decode(before, PASSWORD);
            SyncEngine.checkRevision(baseline, remote, before);
            Vault snapshot = new Vault();
            local.values().forEach(snapshot::add);
            SyncEngine plan = new SyncEngine(snapshot, remote, baseline, ALL, false);
            if (!approve && plan.needsReview()) return plan;
            byte[] after = before;
            if (plan.changed) {
                after = plan.merged.encode(PASSWORD);
                drive.upload(after);
                assert Arrays.equals(after, drive.download());
            }
            plan.removeHere.items.keySet().forEach(local::remove);
            local.putAll(plan.incoming.items);
            plan.next.digest = SyncEngine.digest(after);
            baseline = plan.next;
            return plan;
        }

        SyncEngine automatic() throws Exception {
            SyncEngine plan = sync(false);
            if (plan.needsReview()) throw new AssertionError("Unexpected review");
            return plan;
        }
    }

    private static void converged(Device left, Device right, Vault.Item... wanted)
            throws Exception {
        Vault expected = new Vault();
        Arrays.stream(wanted).forEach(expected::add);
        Vault stored = Vault.decode(DriveTest.authorized().download(), PASSWORD);
        assert stored.items.equals(expected.items);
        assert left.local.equals(expected.items);
        assert right.local.equals(expected.items);
        assert left.baseline.revision == stored.revision
                && right.baseline.revision == stored.revision;
        assert left.baseline.digest.equals(right.baseline.digest);
    }

    public static void main(String[] args) throws Exception {
        DriveTest.installMock();
        Device left = new Device();
        Device right = new Device();
        var a = bookmark("Left", "a");
        var b = bookmark("Right", "b");
        var original = bookmark("Shared", "shared");
        var early = visit(13350000000000000L);
        var middle = visit(early.time() + 1);
        var late = visit(early.time() + 2);
        left.add(a, original, early, middle);
        right.add(b, late);
        left.automatic();
        SyncEngine both = right.automatic();
        assert both.incoming.bookmarks() == 2 && both.incoming.visits == 2;
        assert both.outgoing.bookmarks() == 1 && both.outgoing.visits == 1;
        left.automatic();
        converged(left, right, a, b, original, early, middle, late);
        System.out.println(
                "PASS two profiles exchange encrypted bookmarks and distinct same-URL visits");

        left.delete(b, late);
        right.delete(a, early);
        left.automatic();
        SyncEngine deletes = right.automatic();
        assert deletes.removeHere.bookmarks() == 1 && deletes.removeHere.visits == 1;
        assert deletes.removeThere.bookmarks() == 1 && deletes.removeThere.visits == 1;
        left.automatic();
        converged(left, right, original, middle);
        int version = DriveTest.version;
        assert !left.automatic().changed && !right.automatic().changed;
        assert DriveTest.version == version;
        System.out.println("PASS independent deletions propagate both ways and do not return");

        var first = bookmark("Edited on left", "shared");
        var second = bookmark("Edited on right", "shared");
        left.delete(original);
        right.delete(original);
        left.add(first);
        right.add(second);
        left.automatic();
        byte[] saved = DriveTest.cloud.clone();
        var checkpoint = right.baseline;
        SyncEngine conflict = right.sync(false);
        assert conflict.needsReview() && conflict.conflicts == 1;
        assert right.baseline == checkpoint && Arrays.equals(saved, DriveTest.cloud);
        assert right.local.size() == 2 && right.local.containsKey(second.key());
        assert right.sync(true).merged.bookmarks() == 2;
        left.automatic();
        converged(left, right, first, second, middle);
        System.out.println(
                "PASS competing edits pause automatic sync and approved merge keeps both");

        var extra = bookmark("Remote", "remote");
        var mine = bookmark("Local", "local");
        right.add(extra);
        left.add(mine);
        var prior = left.baseline;
        DriveTest.beforePatch =
                () -> {
                    try {
                        right.automatic();
                    } catch (Exception e) {
                        throw new AssertionError(e);
                    }
                };
        try {
            left.automatic();
            throw new AssertionError("A stale conditional write succeeded");
        } catch (SyncEngine.Changed expected) {
            assert left.baseline == prior;
            assert left.local.containsKey(mine.key());
            assert !left.local.containsKey(extra.key());
            var remote = Vault.decode(DriveTest.cloud, PASSWORD);
            assert remote.items.containsKey(extra.key()) && !remote.items.containsKey(mine.key());
        }
        left.automatic();
        right.automatic();
        converged(left, right, first, second, middle, extra, mine);
        System.out.println(
                "PASS concurrent update after version check rejects stale write and retry"
                    + " converges");
    }
}

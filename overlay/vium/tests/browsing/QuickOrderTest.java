package org.chromium.chrome.browser.local;

import java.util.List;

public final class QuickOrderTest {
    public static void main(String[] args) {
        var defaults = List.of("BOOKMARKS", "HISTORY", "DOWNLOADS", "NEW_TAB", "FIND", "SETTINGS");
        var original = QuickOrder.read(defaults, "");
        assert original.keys().equals(defaults);
        assert original.pinned().isEmpty();
        var moved = original.move("SETTINGS", "HISTORY").pin("HISTORY");
        assert moved.keys().subList(0, 4).equals(
                List.of("BOOKMARKS", "SETTINGS", "HISTORY", "DOWNLOADS"));
        assert moved.move("SETTINGS", "FIND").keys().equals(defaults);
        assert moved.pin("FIND").pinned().equals("FIND");
        assert moved.pin("").pinned().isEmpty();
        assert moved.move("UNKNOWN", "FIND").equals(moved);
        assert moved.move("FIND", "UNKNOWN").equals(moved);
        assert moved.move("FIND", "FIND").equals(moved);
        assert moved.pin("UNKNOWN").equals(moved);
        assert QuickOrder.read(defaults, moved.save()).equals(moved);
        var restored = QuickOrder.read(defaults, "OLD,NEW_TAB,NEW_TAB,,FIND|OLD");
        assert restored.keys().equals(
                List.of("NEW_TAB", "FIND", "BOOKMARKS", "HISTORY", "DOWNLOADS", "SETTINGS"));
        assert restored.pinned().isEmpty();
        for (String from : defaults) {
            for (String to : defaults) {
                var result = moved.move(from, to);
                assert result.keys().indexOf(from) == moved.keys().indexOf(to);
                assert result.keys().size() == defaults.size() && result.keys().containsAll(defaults);
                assert result.pinned().equals("HISTORY");
                assert QuickOrder.read(defaults, result.save()).equals(result);
            }
        }
        System.out.println("Quick actions: ordering, pinning and preference migration passed");
    }
}

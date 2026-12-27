package org.chromium.chrome.browser.local;

import java.util.ArrayList;
import java.util.List;

record QuickOrder(List<String> keys, String pinned) {
    static final String PREF = "quick_actions";

    static QuickOrder read(List<String> defaults, String value) {
        var parts = value.split("\\|", 2);
        var keys = new ArrayList<String>();
        for (String key : parts[0].split(",")) {
            if (defaults.contains(key) && !keys.contains(key)) keys.add(key);
        }
        for (String key : defaults) {
            if (!keys.contains(key)) keys.add(key);
        }
        String pinned = parts.length == 2 && keys.contains(parts[1]) ? parts[1] : "";
        return new QuickOrder(List.copyOf(keys), pinned);
    }

    QuickOrder move(String key, String target) {
        int index = keys.indexOf(target);
        if (index < 0 || key.equals(target)) return this;
        var result = new ArrayList<>(keys);
        if (!result.remove(key)) return this;
        result.add(index, key);
        return new QuickOrder(List.copyOf(result), pinned);
    }

    QuickOrder pin(String key) {
        return keys.contains(key) || key.isEmpty() ? new QuickOrder(keys, key) : this;
    }

    String save() {
        return String.join(",", keys) + "|" + pinned;
    }
}

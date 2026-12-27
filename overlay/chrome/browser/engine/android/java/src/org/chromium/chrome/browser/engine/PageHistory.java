package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@NullMarked
public record PageHistory(int currentIndex, List<String> urls) {
    public PageHistory {
        urls = Collections.unmodifiableList(new ArrayList<>(urls));
    }
}

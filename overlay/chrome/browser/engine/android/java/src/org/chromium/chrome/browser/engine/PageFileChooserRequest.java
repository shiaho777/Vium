package org.chromium.chrome.browser.engine;

import android.net.Uri;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

@NullMarked
public record PageFileChooserRequest(
        Mode mode,
        List<String> acceptedTypes,
        boolean capture,
        boolean readWrite,
        @Nullable String filename,
        Consumer<@Nullable List<Uri>> result) {
    public enum Mode {
        OPEN,
        OPEN_MULTIPLE,
        OPEN_FOLDER,
        SAVE
    }

    public PageFileChooserRequest {
        acceptedTypes = Collections.unmodifiableList(new ArrayList<>(acceptedTypes));
    }

    public void respond(@Nullable List<Uri> files) {
        result.accept(files);
    }
}

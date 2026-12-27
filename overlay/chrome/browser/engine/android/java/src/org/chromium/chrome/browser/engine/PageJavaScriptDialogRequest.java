package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.function.Consumer;

@NullMarked
public record PageJavaScriptDialogRequest(
        Type kind,
        @Nullable String documentUrl,
        @Nullable String requestingUrl,
        String message,
        @Nullable String initialValue,
        Consumer<@Nullable String> result) {
    public enum Type {
        ALERT,
        CONFIRM,
        PROMPT,
        BEFORE_UNLOAD,
        BEFORE_RELOAD
    }

    public boolean isBeforeUnload() {
        return kind == Type.BEFORE_UNLOAD || kind == Type.BEFORE_RELOAD;
    }

    public void respond(@Nullable String value) {
        result.accept(value);
    }
}

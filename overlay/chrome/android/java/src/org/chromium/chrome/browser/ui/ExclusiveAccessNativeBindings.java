package org.chromium.chrome.browser.ui;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public interface ExclusiveAccessNativeBindings {
    ExclusiveAccessManager.Natives manager();

    ExclusiveAccessContext.Natives context();

    static @Nullable ExclusiveAccessNativeBindings get() {
        return Holder.INSTANCE;
    }

    static ExclusiveAccessNativeBindings require() {
        var bindings = get();
        if (bindings == null) throw new IllegalStateException("Missing native exclusive access");
        return bindings;
    }

    final class Holder {
        private static final @Nullable ExclusiveAccessNativeBindings INSTANCE =
                ServiceLoaderUtil.maybeCreate(ExclusiveAccessNativeBindings.class);
    }
}

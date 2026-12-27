package org.chromium.components.omnibox;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public interface AutocompleteModelBindings {
    @Nullable AutocompleteModelBindings INSTANCE =
            ServiceLoaderUtil.maybeCreate(AutocompleteModelBindings.class);

    AutocompleteMatch.Natives getMatchBindings();

    AutocompleteResult.Natives getResultBindings();

    static AutocompleteModelBindings require() {
        var bindings = INSTANCE;
        if (bindings == null) throw new IllegalStateException("Missing native autocomplete bindings");
        return bindings;
    }
}

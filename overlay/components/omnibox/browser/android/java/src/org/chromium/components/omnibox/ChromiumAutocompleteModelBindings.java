package org.chromium.components.omnibox;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(AutocompleteModelBindings.class)
public final class ChromiumAutocompleteModelBindings implements AutocompleteModelBindings {
    @Override
    public AutocompleteMatch.Natives getMatchBindings() {
        return AutocompleteMatchJni.get();
    }

    @Override
    public AutocompleteResult.Natives getResultBindings() {
        return AutocompleteResultJni.get();
    }
}

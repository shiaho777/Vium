package org.chromium.chrome.browser.omnibox.suggestions;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(AutocompleteController.NativeBindings.class)
public final class ChromiumAutocompleteBindings implements AutocompleteController.NativeBindings {
    @Override
    public AutocompleteController.Natives get() {
        return AutocompleteControllerJni.get();
    }
}

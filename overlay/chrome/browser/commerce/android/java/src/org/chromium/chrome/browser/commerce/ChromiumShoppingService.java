package org.chromium.chrome.browser.commerce;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.components.commerce.core.ShoppingService;

@NullMarked
@ServiceImpl(ShoppingServiceFactory.Backend.class)
public final class ChromiumShoppingService implements ShoppingServiceFactory.Backend {
    @Override
    public @Nullable ShoppingService getForProfile(Profile profile) {
        return ShoppingServiceFactoryJni.get().getForProfile(profile);
    }
}

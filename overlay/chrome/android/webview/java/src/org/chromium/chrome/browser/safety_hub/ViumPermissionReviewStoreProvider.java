package org.chromium.chrome.browser.safety_hub;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.engine.PagePermissionSettings;
import org.chromium.chrome.browser.init.ChromeBrowserInitializer;
import org.chromium.chrome.browser.profiles.Profile;

@NullMarked
@ServiceImpl(UnusedSitePermissionsBridge.LocalStoreProvider.class)
public final class ViumPermissionReviewStoreProvider implements UnusedSitePermissionsBridge.LocalStoreProvider {
    @Override
    public PagePermissionSettings.@Nullable Store getStore(Profile profile) {
        return ChromeBrowserInitializer.getInstance().getSitePermissionStore(profile);
    }
}

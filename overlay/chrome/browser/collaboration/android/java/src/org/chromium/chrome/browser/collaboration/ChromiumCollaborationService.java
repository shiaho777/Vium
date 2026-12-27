package org.chromium.chrome.browser.collaboration;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.components.collaboration.CollaborationService;

@NullMarked
@ServiceImpl(CollaborationServiceFactory.NativeBindings.class)
public final class ChromiumCollaborationService implements CollaborationServiceFactory.NativeBindings {
    @Override
    public CollaborationService getForProfile(Profile profile) {
        return CollaborationServiceFactoryJni.get().getForProfile(profile);
    }
}

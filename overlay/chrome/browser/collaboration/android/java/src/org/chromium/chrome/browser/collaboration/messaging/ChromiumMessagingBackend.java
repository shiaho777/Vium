package org.chromium.chrome.browser.collaboration.messaging;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.components.collaboration.messaging.MessagingBackendService;

@NullMarked
@ServiceImpl(MessagingBackendServiceFactory.NativeBindings.class)
public final class ChromiumMessagingBackend implements MessagingBackendServiceFactory.NativeBindings {
    @Override
    public MessagingBackendService getForProfile(Profile profile) {
        return MessagingBackendServiceFactoryJni.get().getForProfile(profile);
    }
}

package org.chromium.chrome.browser.reader_mode;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.components.web_distiller.core.WebDistillerService;

@NullMarked
@ServiceImpl(ReaderModeServiceFactory.Backend.class)
public final class ChromiumReaderModeService implements ReaderModeServiceFactory.Backend {
    @Override
    public WebDistillerService getForProfile(Profile profile) {
        return ReaderModeServiceFactoryJni.get().getForProfile(profile);
    }
}

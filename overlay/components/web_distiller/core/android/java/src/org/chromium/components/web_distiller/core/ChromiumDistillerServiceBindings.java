package org.chromium.components.web_distiller.core;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(WebDistillerService.NativeBindings.class)
public final class ChromiumDistillerServiceBindings implements WebDistillerService.NativeBindings {
    @Override
    public long getDistilledPagePrefsPtr(long nativeService) {
        return WebDistillerServiceJni.get().getDistilledPagePrefsPtr(nativeService);
    }
}

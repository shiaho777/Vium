package org.chromium.components.webapps.pwa_universal_install;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.content_public.browser.WebContents;

@NullMarked
@ServiceImpl(PwaUniversalInstallBottomSheetCoordinator.NativeBindings.class)
public final class ChromiumUniversalInstallBindings
        implements PwaUniversalInstallBottomSheetCoordinator.NativeBindings {
    @Override
    public void fetchAppData(PwaUniversalInstallBottomSheetCoordinator self, WebContents webContents) {
        PwaUniversalInstallBottomSheetCoordinatorJni.get().fetchAppData(self, webContents);
    }
}

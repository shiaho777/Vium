package org.chromium.components.page_info;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(PageInfoNativeBindings.class)
public final class ChromiumPageInfoNativeBindings implements PageInfoNativeBindings {
    @Override
    public CertificateChainHelper.Natives getCertificateChainHelper() {
        return CertificateChainHelperJni.get();
    }

    @Override
    public ConnectionInfoView.Natives getConnectionInfoView() {
        return ConnectionInfoViewJni.get();
    }

    @Override
    public PageInfoConnectionSecurityController.Natives getConnectionSecurityController() {
        return PageInfoConnectionSecurityControllerJni.get();
    }

    @Override
    public PageInfoController.Natives getController() {
        return PageInfoControllerJni.get();
    }
}

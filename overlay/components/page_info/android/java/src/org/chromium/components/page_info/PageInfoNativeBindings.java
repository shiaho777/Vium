package org.chromium.components.page_info;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public interface PageInfoNativeBindings {
    @Nullable PageInfoNativeBindings INSTANCE =
            ServiceLoaderUtil.maybeCreate(PageInfoNativeBindings.class);

    CertificateChainHelper.Natives getCertificateChainHelper();

    ConnectionInfoView.Natives getConnectionInfoView();

    PageInfoConnectionSecurityController.Natives getConnectionSecurityController();

    PageInfoController.Natives getController();

    static PageInfoNativeBindings require() {
        var bindings = INSTANCE;
        if (bindings == null) throw new IllegalStateException("Missing Chromium page info bindings");
        return bindings;
    }
}

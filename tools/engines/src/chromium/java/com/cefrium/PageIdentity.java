package com.cefrium;

import org.chromium.components.page_info.CertificateChainHelper;
import org.chromium.components.security_state.ConnectionSecurityLevel;
import org.chromium.components.security_state.SecurityStateModel;

public final class PageIdentity {
    private PageIdentity() {}

    public static byte[][] certificate(CefriumBrowser browser,String url) {
        if (url == null || !url.startsWith("https://")) return null;
        var page = browser.getWebContents();
        if (page == null || page.isDestroyed() || !url.equals(page.getLastCommittedUrl().getSpec())) return null;
        if (SecurityStateModel.getSecurityLevelForWebContents(page) != ConnectionSecurityLevel.SECURE) return null;
        return CertificateChainHelper.getCertificateChain(page);
    }
}

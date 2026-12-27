package org.chromium.chrome.browser.policy;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.content_public.browser.WebContents;

@NullMarked
@ServiceImpl(PolicyAuditor.CertificateAudit.class)
public final class ChromiumCertificateAudit implements PolicyAuditor.CertificateAudit {
    @Override
    public int getCertificateFailure(WebContents webContents) {
        return PolicyAuditorJni.get().getCertificateFailure(webContents);
    }
}

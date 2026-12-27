package org.chromium.chrome.browser.engine.webview;

import android.net.InetAddresses;
import android.net.Uri;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PrimaryPageNavigation;
import org.chromium.components.security_state.ConnectionMaliciousContentStatus;
import org.chromium.components.security_state.ConnectionSecurityLevel;

import java.security.cert.CertificateEncodingException;
import java.util.Locale;

@NullMarked
final class WebViewPageSecurity {
    private @Nullable String mCommittedUrl;
    private boolean mErrorPage;
    private boolean mCertificateRejected;
    private boolean mUnsafePage;
    private @Nullable String mPendingRejectedCertificateUrl;
    private @Nullable String mPendingThreatUrl;
    private @ConnectionMaliciousContentStatus int mPendingThreat;
    private @ConnectionMaliciousContentStatus int mThreat;

    void reset() {
        mCommittedUrl = null;
        mErrorPage = false;
        mCertificateRejected = false;
        mUnsafePage = false;
        mPendingRejectedCertificateUrl = null;
        mPendingThreatUrl = null;
        mThreat = ConnectionMaliciousContentStatus.NONE;
    }

    void onCertificateRejected(String url) {
        mPendingRejectedCertificateUrl = url;
    }

    boolean hasCommittedCertificateError() {
        return mCertificateRejected;
    }

    boolean wasCertificateRejected(String url) {
        return url.equals(mPendingRejectedCertificateUrl);
    }

    void onUnsafeNavigation(String url, int threatType) {
        mPendingThreatUrl = url;
        mPendingThreat =
                switch (threatType) {
                    case WebViewClient.SAFE_BROWSING_THREAT_MALWARE ->
                            ConnectionMaliciousContentStatus.MALWARE;
                    case WebViewClient.SAFE_BROWSING_THREAT_PHISHING ->
                            ConnectionMaliciousContentStatus.SOCIAL_ENGINEERING;
                    case WebViewClient.SAFE_BROWSING_THREAT_UNWANTED_SOFTWARE ->
                            ConnectionMaliciousContentStatus.UNWANTED_SOFTWARE;
                    case WebViewClient.SAFE_BROWSING_THREAT_BILLING ->
                            ConnectionMaliciousContentStatus.BILLING;
                    default -> ConnectionMaliciousContentStatus.NONE;
                };
    }

    void onNavigationFinished(PrimaryPageNavigation navigation) {
        if (!navigation.committed()) return;
        mCommittedUrl = navigation.url();
        if (navigation.sameDocument()) return;
        mErrorPage = navigation.errorPage();
        mCertificateRejected = mErrorPage && wasCertificateRejected(navigation.url());
        mUnsafePage = mCommittedUrl.equals(mPendingThreatUrl);
        mThreat = mUnsafePage ? mPendingThreat : ConnectionMaliciousContentStatus.NONE;
        mPendingRejectedCertificateUrl = null;
        mPendingThreatUrl = null;
    }

    @ConnectionMaliciousContentStatus
    int getMaliciousContentStatus(@Nullable WebView view) {
        return view != null && mCommittedUrl != null && mCommittedUrl.equals(view.getUrl())
                ? mThreat
                : ConnectionMaliciousContentStatus.NONE;
    }

    @ConnectionSecurityLevel
    int getSecurityLevel(@Nullable WebView view) {
        String url = mCommittedUrl;
        if (view == null || url == null || !url.equals(view.getUrl())) {
            return ConnectionSecurityLevel.NONE;
        }
        if (mCertificateRejected || mUnsafePage) {
            return ConnectionSecurityLevel.DANGEROUS;
        }
        if (mErrorPage) return ConnectionSecurityLevel.NONE;

        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme();
        if ("https".equals(scheme)) {
            return view.getSettings().getMixedContentMode() == WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            && view.getCertificate() != null
                    ? ConnectionSecurityLevel.SECURE
                    : ConnectionSecurityLevel.NONE;
        }
        if ("data".equals(scheme) || ("http".equals(scheme) && !isLoopback(uri.getHost()))) {
            return ConnectionSecurityLevel.WARNING;
        }
        return ConnectionSecurityLevel.NONE;
    }

    byte @Nullable [][] getCertificateChain(@Nullable WebView view) {
        String url = mCommittedUrl;
        if (view == null
                || url == null
                || mErrorPage
                || !url.equals(view.getUrl())
                || !"https".equals(Uri.parse(url).getScheme())) {
            return null;
        }
        var sslCertificate = view.getCertificate();
        if (sslCertificate == null) return null;
        var certificate = sslCertificate.getX509Certificate();
        if (certificate == null) return null;
        try {
            return new byte[][] {certificate.getEncoded()};
        } catch (CertificateEncodingException error) {
            return null;
        }
    }

    @Nullable String getVisibleDocumentUrl(@Nullable WebView view) {
        return view != null
                        && mCommittedUrl != null
                        && !mErrorPage
                        && !mUnsafePage
                        && mCommittedUrl.equals(view.getUrl())
                ? mCommittedUrl
                : null;
    }

    static boolean isLoopback(@Nullable String host) {
        if (host == null) return false;
        String name = host.toLowerCase(Locale.ROOT);
        if (name.endsWith(".")) name = name.substring(0, name.length() - 1);
        if (name.equals("localhost") || name.endsWith(".localhost")) return true;
        if (name.startsWith("[") && name.endsWith("]")) {
            name = name.substring(1, name.length() - 1);
        }
        return InetAddresses.isNumericAddress(name)
                && InetAddresses.parseNumericAddress(name).isLoopbackAddress();
    }
}

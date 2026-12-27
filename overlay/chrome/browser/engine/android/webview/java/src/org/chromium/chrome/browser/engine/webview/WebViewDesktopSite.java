package org.chromium.chrome.browser.engine.webview;

import android.webkit.WebSettings;

import androidx.webkit.UserAgentMetadata;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewFeature;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.List;
import java.util.regex.Pattern;

@NullMarked
final class WebViewDesktopSite {
    private static final Pattern CHROME_VERSION = Pattern.compile("\\bChrome/([0-9]+)\\.");

    private final WebSettings mSettings;
    private final boolean mOriginalWideViewport;
    private final boolean mOriginalOverviewMode;
    private final @Nullable String mDesktopUserAgent;
    private @Nullable UserAgentMetadata mOriginalMetadata;
    private boolean mEnabled;

    WebViewDesktopSite(WebSettings settings) {
        mSettings = settings;
        mOriginalWideViewport = settings.getUseWideViewPort();
        mOriginalOverviewMode = settings.getLoadWithOverviewMode();
        var version = CHROME_VERSION.matcher(settings.getUserAgentString());
        mDesktopUserAgent =
                version.find()
                        ? "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) "
                                + "Chrome/"
                                + version.group(1)
                                + ".0.0.0 Safari/537.36"
                        : null;
    }

    boolean isSupported() {
        return mDesktopUserAgent != null;
    }

    boolean isEnabled() {
        return mEnabled;
    }

    boolean setEnabled(boolean enabled) {
        if (mEnabled == enabled || mDesktopUserAgent == null) return false;
        if (enabled) setMetadata(true);
        mSettings.setUseWideViewPort(enabled || mOriginalWideViewport);
        mSettings.setLoadWithOverviewMode(enabled || mOriginalOverviewMode);
        mSettings.setUserAgentString(enabled ? mDesktopUserAgent : null);
        if (!enabled) setMetadata(false);
        mEnabled = enabled;
        return true;
    }

    private void setMetadata(boolean desktop) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return;
        if (desktop) {
            UserAgentMetadata original = WebSettingsCompat.getUserAgentMetadata(mSettings);
            mOriginalMetadata = original;
            var builder =
                    new UserAgentMetadata.Builder(original)
                            .setPlatform("Linux")
                            .setPlatformVersion("")
                            .setArchitecture("x86")
                            .setModel("")
                            .setBitness(64)
                            .setWow64(false)
                            .setMobile(false);
            if (WebViewFeature.isFeatureSupported(
                    WebViewFeature.USER_AGENT_METADATA_FORM_FACTORS)) {
                builder.setFormFactors(List.of(UserAgentMetadata.FORM_FACTOR_DESKTOP));
            }
            WebSettingsCompat.setUserAgentMetadata(mSettings, builder.build());
        } else if (mOriginalMetadata != null) {
            WebSettingsCompat.setUserAgentMetadata(mSettings, mOriginalMetadata);
            mOriginalMetadata = null;
        }
    }
}

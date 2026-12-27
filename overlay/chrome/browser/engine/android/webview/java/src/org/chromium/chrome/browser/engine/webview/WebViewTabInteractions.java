package org.chromium.chrome.browser.engine.webview;

import android.net.Uri;
import android.webkit.WebView;

import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.chromium.base.Log;
import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.engine.PageSession;

import java.util.Set;
import java.util.function.BooleanSupplier;

@NullMarked
final class WebViewTabInteractions implements PageSession.InteractionTracker {
    private static final String TAG = "WebViewTabInteractions";
    private static final String MESSAGE_OBJECT = "ViumTabInteractions";
    private static final String FORM_SCRIPT =
            """
            (() => {
                if (window !== window.top || !['http:', 'https:'].includes(location.protocol)) return;
                let reported = false;
                const onFormEvent = event => {
                    if (reported || !event.isTrusted) return;
                    const target = event.target;
                    const editable = target instanceof HTMLTextAreaElement
                        || target instanceof HTMLSelectElement
                        || (target instanceof HTMLInputElement
                            && !['button', 'hidden', 'reset', 'submit'].includes(target.type));
                    const submitted = event.type === 'submit' && target instanceof HTMLFormElement
                        && navigator.userActivation.isActive;
                    if (!editable && !submitted) return;
                    reported = true;
                    ViumTabInteractions.postMessage('form');
                };
                document.addEventListener('input', onFormEvent, true);
                document.addEventListener('change', onFormEvent, true);
                document.addEventListener('submit', onFormEvent, true);
            })();
            """;

    private boolean mHadUserInteraction;
    private boolean mHadFormInteractionInCurrentPage;
    private boolean mHadFormInteractionInSession;

    void attach(WebView view, BooleanSupplier canRecord) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)) {
            return;
        }
        var origins = Set.of("*");
        try {
            var world = WebViewCompat.getExecutionWorld(view, "vium.tab_interactions");
            WebViewCompat.addWebMessageListener(
                    view,
                    MESSAGE_OBJECT,
                    origins,
                    world,
                    (source, message, origin, mainFrame, reply) -> {
                        String url = view.getUrl();
                        if (source == view && mainFrame && canRecord.getAsBoolean()
                                && url != null && isSameWebOrigin(origin, Uri.parse(url))
                                && message.getType() == WebMessageCompat.TYPE_STRING
                                && "form".equals(message.getData())) {
                            mHadFormInteractionInCurrentPage = true;
                            mHadFormInteractionInSession = true;
                        }
                    });
            WebViewCompat.addJavaScriptOnEvent(
                    view, FORM_SCRIPT, WebViewCompat.INJECTION_EVENT_DOCUMENT_START, origins, world);
        } catch (IllegalArgumentException | UnsupportedOperationException failure) {
            Log.w(TAG, "Could not observe WebView form interactions", failure);
        }
    }

    private static boolean isSameWebOrigin(Uri origin, Uri document) {
        String scheme = origin.getScheme();
        String host = origin.getHost();
        return scheme != null && (scheme.equals("http") || scheme.equals("https"))
                && scheme.equals(document.getScheme())
                && host != null && host.equalsIgnoreCase(document.getHost())
                && effectivePort(origin) == effectivePort(document);
    }

    private static int effectivePort(Uri uri) {
        int port = uri.getPort();
        if (port != -1) return port;
        return "https".equals(uri.getScheme()) ? 443 : 80;
    }

    void recordUserInteraction() {
        mHadUserInteraction = true;
    }

    void onNewPage() {
        mHadFormInteractionInCurrentPage = false;
    }

    @Override
    public boolean hadUserInteraction() {
        return mHadUserInteraction;
    }

    @Override
    public boolean hadFormInteractionInCurrentPage() {
        return mHadFormInteractionInCurrentPage;
    }

    @Override
    public boolean hadFormInteractionInSession() {
        return mHadFormInteractionInSession;
    }

    @Override
    public void reset() {
        mHadUserInteraction = false;
        mHadFormInteractionInCurrentPage = false;
        mHadFormInteractionInSession = false;
    }
}

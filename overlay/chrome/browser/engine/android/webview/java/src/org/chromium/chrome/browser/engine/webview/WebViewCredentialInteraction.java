package org.chromium.chrome.browser.engine.webview;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.WebView;

import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONException;
import org.json.JSONObject;

import org.chromium.base.Log;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PageCredentialDelegate;

import java.util.Set;
import java.util.function.Predicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

@NullMarked
final class WebViewCredentialInteraction {
    private static final String TAG = "ViumWebCredentials";
    private static final String MESSAGE_OBJECT = "ViumCredentials";
    private static final long MAX_USER_INTERACTION_AGE_MS = 10_000;
    private static final long SUBMISSION_TIMEOUT_MS = 30_000;
    static final String FORM_SCRIPT = """
            (() => {
                if (window !== window.top || location.protocol !== 'https:') return;
                const channel = ViumCredentials;
                const send = channel.postMessage.bind(channel);
                const inputSetter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
                let filling;
                let requestSequence = 0;
                const getFormFields = form => {
                    if (!(form instanceof HTMLFormElement) || form.method.toLowerCase() !== 'post'
                        || !['', '_self'].includes(form.target.toLowerCase())) return null;
                    let action;
                    try { action = new URL(form.action, location.href); } catch (_) { return null; }
                    if (action.origin !== location.origin || action.username || action.password) return null;
                    const inputs = Array.from(form.elements).filter(element =>
                        element instanceof HTMLInputElement && !element.disabled && !element.readOnly
                        && element.getClientRects().length > 0);
                    const passwords = inputs.filter(input => input.type === 'password');
                    const hint = field => field.autocomplete.toLowerCase().trim().split(/\\s+/).pop();
                    const current = passwords.filter(field => hint(field) === 'current-password');
                    const password = passwords.length === 1 ? passwords[0] :
                        current.length === 1 && passwords.every(field => field === current[0]
                        || hint(field) === 'new-password') ? current[0] : null;
                    if (!password || ['new-password','one-time-code'].includes(hint(password))) return null;
                    const candidates = inputs.slice(0, inputs.indexOf(password)).filter(input =>
                        ['text', 'email', 'tel'].includes(input.type) && hint(input) !== 'one-time-code');
                    const username = candidates.find(input => hint(input) === 'username')
                        || candidates[candidates.length - 1] || null;
                    return {form, action: action.href, username, password, change:passwords.length > 1};
                };
                document.addEventListener('submit', event => {
                    if (!event.isTrusted || !navigator.userActivation.isActive) return;
                    const form = event.target;
                    if (!(form instanceof HTMLFormElement)) return;
                    const fields = getFormFields(form);
                    if (!fields) {
                        if (form.method.toLowerCase() !== 'post' || !['','_self'].includes(form.target.toLowerCase())) return;
                        let action;
                        try { action = new URL(form.action,location.href); } catch (_) { return; }
                        if (action.origin !== location.origin || action.username || action.password) return;
                        const inputs = Array.from(form.elements).filter(field => field instanceof HTMLInputElement);
                        if (inputs.some(field => field.type === 'password')) return;
                        const names = inputs.filter(field => ['text','email','tel'].includes(field.type)
                            && !field.disabled && !field.readOnly && field.getClientRects().length
                            && field.autocomplete.toLowerCase().split(/\\s+/).includes('username'));
                        if (names.length === 1 && names[0].value)
                            send(JSON.stringify({type:'username',url:location.href,action:action.href,username:names[0].value}));
                        return;
                    }
                    if (fields.change || !fields.password.value) return;
                    send(JSON.stringify({type:'submit', url:location.href, action:fields.action,
                        username:fields.username ? fields.username.value : '', password:fields.password.value}));
                }, true);
                document.addEventListener('focusin', event => {
                    filling = null;
                    if (!event.isTrusted || !(event.target instanceof HTMLInputElement)) return;
                    const fields = getFormFields(event.target.form);
                    if (!fields || fields.password !== event.target || fields.password.value) return;
                    const requestId = String(++requestSequence);
                    filling = {fields, requestId};
                    send(JSON.stringify({type:'fill', url:location.href, action:fields.action, requestId}));
                }, true);
                channel.addEventListener('message', event => {
                    let response;
                    try { response = JSON.parse(event.data); } catch (_) { return; }
                    if (!filling || !response || response.requestId !== filling.requestId) return;
                    const fields = filling.fields;
                    filling = null;
                    if (document.activeElement !== fields.password || !fields.password.isConnected
                        || fields.password.value || fields.password.form !== fields.form) return;
                    const current = getFormFields(fields.form);
                    if (!current || current.action !== fields.action || current.password !== fields.password
                        || current.username !== fields.username) return;
                    const apply = (field, value) => {
                        inputSetter.call(field, value);
                        field.dispatchEvent(new Event('input', {bubbles:true}));
                        field.dispatchEvent(new Event('change', {bubbles:true}));
                    };
                    if (fields.username && fields.username.value && fields.username.value !== response.username) return;
                    if (fields.username && !fields.username.value && typeof response.username === 'string') {
                        apply(fields.username, response.username);
                    }
                    const verified = getFormFields(fields.form);
                    if (verified && verified.password === fields.password && verified.action === fields.action
                        && verified.username === fields.username && document.activeElement === fields.password
                        && !fields.password.value && typeof response.password === 'string')
                        apply(fields.password, response.password);
                });
            })();
            """;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Supplier<@Nullable PageCredentialDelegate> mDelegate;
    private final Predicate<WebView> mSecureAndVisible;
    private final Supplier<@Nullable String> mCommittedUrl;
    private long mLastUserInteraction = Long.MIN_VALUE;
    private long mDocumentGeneration;
    private long mSubmissionSequence;
    private @Nullable PendingSubmission mPending;
    private String mUsername = "";
    private String mUsernameOrigin = "";
    private long mUsernameExpires;
    private long mUsernameGeneration;

    private void rememberUsername(String origin,String name) {
        if (name.isBlank() || name.length() > 1024) return;
        mUsername = name;
        mUsernameOrigin = origin;
        mUsernameExpires = SystemClock.elapsedRealtime() + 120000;
        mUsernameGeneration = mDocumentGeneration;
        mHandler.postDelayed(() -> {
            if (SystemClock.elapsedRealtime() >= mUsernameExpires) clearUsername();
        },120000);
    }

    private void clearUsername() {
        mUsername = "";
        mUsernameOrigin = "";
        mUsernameExpires = 0;
    }

    private record PendingSubmission(String sourceUrl, String actionUrl, String origin,
            PageCredentialDelegate.Login credential, long sourceGeneration, long sequence) {}

    WebViewCredentialInteraction(Supplier<@Nullable PageCredentialDelegate> delegate,
            Predicate<WebView> secureAndVisible, Supplier<@Nullable String> committedUrl) {
        mDelegate = delegate;
        mSecureAndVisible = secureAndVisible;
        mCommittedUrl = committedUrl;
    }

    void attach(WebView view) {
        var origins = Set.of("*");
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)) {
                var world = WebViewCompat.getExecutionWorld(view, "vium.credentials");
                WebViewCompat.addWebMessageListener(view, MESSAGE_OBJECT, origins, world,
                        this::onMessage);
                WebViewCompat.addJavaScriptOnEvent(view, FORM_SCRIPT,
                        WebViewCompat.INJECTION_EVENT_DOCUMENT_START, origins, world);
            } else if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
                    && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addWebMessageListener(view, MESSAGE_OBJECT, origins, this::onMessage);
                WebViewCompat.addDocumentStartJavaScript(view, FORM_SCRIPT, origins);
            }
        } catch (IllegalArgumentException | UnsupportedOperationException failure) {
            Log.w(TAG, "Could not initialize credential form interaction", failure);
        }
    }

    void recordUserInteraction() {
        mLastUserInteraction = SystemClock.elapsedRealtime();
    }

    private boolean hadRecentUserInteraction() {
        return mLastUserInteraction != Long.MIN_VALUE
                && SystemClock.elapsedRealtime() - mLastUserInteraction <= MAX_USER_INTERACTION_AGE_MS;
    }

    private static @Nullable String httpsOrigin(String url) {
        Uri uri = Uri.parse(url);
        if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null) return null;
        return WebViewPermissionRequests.httpOrigin(url, false);
    }

    private boolean isEnabled() {
        var delegate = mDelegate.get();
        return delegate != null && delegate.isEnabled();
    }

    private void onMessage(WebView view, WebMessageCompat message, Uri sourceOrigin,
            boolean mainFrame, JavaScriptReplyProxy reply) {
        if (!mainFrame || !isEnabled() || !mSecureAndVisible.test(view)
                || !hadRecentUserInteraction() || message.getType() != WebMessageCompat.TYPE_STRING) {
            return;
        }
        String page = view.getUrl();
        if (page != null) accept(message.getData(), sourceOrigin,
                () -> mSecureAndVisible.test(view) && page.equals(view.getUrl()) && page.equals(mCommittedUrl.get()),
                reply::postMessage);
    }

    void accept(@Nullable String data, Uri sourceOrigin, BooleanSupplier current, Consumer<String> reply) {
        String currentUrl = mCommittedUrl.get();
        if (!current.getAsBoolean() || !isEnabled() || !hadRecentUserInteraction() || currentUrl == null
                || data == null || data.length() > 24_576) return;
        String origin = httpsOrigin(currentUrl);
        if (origin == null || !origin.equals(httpsOrigin(sourceOrigin.toString()))) return;
        try {
            var request = new JSONObject(data);
            String url = request.getString("url");
            String action = request.getString("action");
            if (!currentUrl.equals(url) || !origin.equals(httpsOrigin(action))) return;
            switch (request.getString("type")) {
                case "username" -> rememberUsername(origin,request.getString("username"));
                case "submit" -> receiveSubmission(request, currentUrl, action, origin);
                case "fill" -> receiveFillRequest(current, request, currentUrl, reply);
            }
        } catch (JSONException invalid) {
            return;
        }
    }

    private void receiveSubmission(JSONObject request, String url, String action, String origin)
            throws JSONException {
        String username = request.getString("username");
        if (username.isEmpty() && origin.equals(mUsernameOrigin) && SystemClock.elapsedRealtime() < mUsernameExpires)
            username = mUsername;
        clearUsername();
        String password = request.getString("password");
        if (username.length() > 1024 || password.isEmpty() || password.length() > 4096) return;
        long sequence = ++mSubmissionSequence;
        mPending = new PendingSubmission(url, action, origin,
                new PageCredentialDelegate.Login(username, password), mDocumentGeneration, sequence);
        mHandler.postDelayed(() -> {
            if (mPending != null && mPending.sequence() == sequence) mPending = null;
        }, SUBMISSION_TIMEOUT_MS);
    }

    private boolean isCurrent(BooleanSupplier current, String url, long generation) {
        return generation == mDocumentGeneration && isEnabled() && current.getAsBoolean()
                && url.equals(mCommittedUrl.get());
    }

    private void receiveFillRequest(BooleanSupplier current, JSONObject request, String url,
            Consumer<String> reply) throws JSONException {
        String requestId = request.getString("requestId");
        if (requestId.isEmpty() || requestId.length() > 32) return;
        long generation = mDocumentGeneration;
        var delegate = mDelegate.get();
        if (delegate == null) return;
        delegate.onFillRequested(new PageCredentialDelegate.FillRequest(url, credential -> {
            if (!isCurrent(current, url, generation)) return;
            if (!mUsername.isEmpty() && mUsernameOrigin.equals(httpsOrigin(url))
                    && mUsernameExpires > SystemClock.elapsedRealtime()
                    && !mUsername.equals(credential.username())) return;
            try {
                var response = new JSONObject();
                response.put("requestId", requestId);
                response.put("username", credential.username());
                response.put("password", credential.password());
                reply.accept(response.toString());
            } catch (JSONException | IllegalStateException ignored) {
                return;
            }
        }, () -> isCurrent(current, url, generation)));
    }

    void onNavigationStarted(String url) {
        mDocumentGeneration++;
        if (!mUsernameOrigin.equals(httpsOrigin(url)) || mDocumentGeneration > mUsernameGeneration + 3)
            clearUsername();
        if (mPending == null) return;
        if (!mPending.origin().equals(httpsOrigin(url))) {
            mPending = null;
            return;
        }
        if (mDocumentGeneration == mPending.sourceGeneration() + 1
                && !withoutFragment(url).equals(withoutFragment(mPending.actionUrl()))) {
            mPending = null;
        }
    }

    private static String withoutFragment(String url) {
        return Uri.parse(url).buildUpon().fragment(null).build().toString();
    }

    void onPageFinished(WebView view, String url) {
        onPageFinished(url, () -> mSecureAndVisible.test(view) && url.equals(view.getUrl()),
                (script, reply) -> view.evaluateJavascript(script, reply::accept));
    }

    void onPageFinished(String url, BooleanSupplier current,
            BiConsumer<String, Consumer<@Nullable String>> evaluate) {
        var pending = mPending;
        if (pending == null || pending.sourceGeneration() == mDocumentGeneration) return;
        mPending = null;
        long generation = mDocumentGeneration;
        if (!pending.origin().equals(httpsOrigin(url)) || !isCurrent(current, url, generation)) return;
        evaluate.accept("!Array.from(document.querySelectorAll('input[type=password]'))"
                + ".some(input=>!input.disabled && input.getClientRects().length>0)", result -> {
                    if (!"true".equals(result) || !isCurrent(current, url, generation)) return;
                    var delegate = mDelegate.get();
                    if (delegate == null) return;
                    delegate.onSubmission(new PageCredentialDelegate.Submission(pending.sourceUrl(),
                            pending.actionUrl(), pending.credential(),
                            () -> isCurrent(current, url, generation)));
                });
    }

    void invalidate() {
        clearUsername();
        mDocumentGeneration++;
        mPending = null;
        mLastUserInteraction = Long.MIN_VALUE;
    }
}

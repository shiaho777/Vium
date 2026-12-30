package org.chromium.chrome.browser.engine.webview;

import android.graphics.RectF;
import android.net.Uri;
import android.os.SystemClock;
import android.webkit.WebView;

import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PageAutofillDelegate;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

@NullMarked
final class WebViewAutofillInteraction {
    private static final String MESSAGE_OBJECT = "ViumAutofill";
    private static final long INTERACTION_TIMEOUT_MS = 10_000;
    private static final Set<String> FIELDS = Set.of("name", "given-name", "additional-name",
            "family-name", "organization", "street-address", "address-line1", "address-line2",
            "address-line3", "address-level1", "address-level2", "address-level3", "postal-code",
            "country", "country-name", "honorific-prefix", "tel", "tel-national",
            "tel-country-code", "tel-area-code", "tel-local", "tel-local-prefix", "tel-local-suffix",
            "email", "cc-name", "cc-number", "cc-exp",
            "cc-exp-month", "cc-exp-year", "cc-csc");
    static final String SCRIPT = """
            (() => {
                if (window !== window.top || location.protocol !== 'https:') return;
                const channel = ViumAutofill;
                const send = channel.postMessage.bind(channel);
                const valid = new Set(%s);
                const setters = [HTMLInputElement, HTMLTextAreaElement, HTMLSelectElement]
                    .map(type => [type, Object.getOwnPropertyDescriptor(type.prototype, 'value').set]);
                let active = null, sequence = 0;
                const details = element => {
                    if (!(element instanceof HTMLInputElement || element instanceof HTMLSelectElement
                        || element instanceof HTMLTextAreaElement) || element.disabled || element.readOnly
                        || !element.form || !element.getClientRects().length) return null;
                    if (element instanceof HTMLInputElement && !['text','email','tel','number','month','search']
                        .includes(element.type)) return null;
                    const form = element.form;
                    if (form.method.toLowerCase() !== 'post' || !['','_self'].includes(form.target.toLowerCase())) return null;
                    let action;
                    try { action = new URL(form.action, location.href); } catch (_) { return null; }
                    if (action.origin !== location.origin || action.username || action.password) return null;
                    const tokens = (element.getAttribute('autocomplete') || '').trim().toLowerCase().split(/\\s+/);
                    const type = tokens.pop();
                    if (['home','work','mobile','fax','pager'].includes(tokens.at(-1))
                        && (type === 'email' || type.startsWith('tel'))) tokens.pop();
                    if (!valid.has(type) || tokens.some(token => token !== 'billing' && token !== 'shipping'
                        && !token.startsWith('section-'))) return null;
                    return {element, form, action:action.href, type, section:tokens.join(' '), payment:type.startsWith('cc-')};
                };
                const group = focused => Array.from(focused.form.elements).map(details).filter(field => field
                    && field.section === focused.section && field.payment === focused.payment);
                const sameField = (first, second) => first && second && first.element === second.element
                    && first.form === second.form && first.action === second.action && first.type === second.type
                    && first.section === second.section;
                const request = event => {
                    if (!event.isTrusted || !navigator.userActivation.isActive) return;
                    const focused = details(event.target);
                    if (!focused || document.activeElement !== focused.element) return;
                    if (active && sameField(active.focused, focused)) return;
                    const fields = group(focused);
                    if (!fields.length || fields.length > 64) return;
                    const id = String(++sequence);
                    active = {id, focused, fields};
                    const rect = focused.element.getBoundingClientRect();
                    const viewport = window.visualViewport;
                    const dx = viewport ? viewport.offsetLeft : 0, dy = viewport ? viewport.offsetTop : 0;
                    send(JSON.stringify({type:'fill', id, url:location.href, action:focused.action,
                        field:focused.type, fields:[...new Set(fields.map(field => field.type))],
                        rect:[rect.left-dx,rect.top-dy,rect.right-dx,rect.bottom-dy]}));
                };
                const edited = new WeakSet();
                document.addEventListener('input', event => {
                    if (event.isTrusted && details(event.target)) edited.add(event.target);
                }, true);
                document.addEventListener('submit', event => {
                    const form = event.target;
                    if (!event.isTrusted || !navigator.userActivation.isActive || !(form instanceof HTMLFormElement)
                        || event.defaultPrevented || form.autocomplete === 'off'
                        || ['formaction','formmethod','formtarget'].some(key => event.submitter?.hasAttribute(key))) return;
                    const fields = Array.from(form.elements).map(details).filter(field => field && !field.payment);
                    const changed = fields.filter(field => edited.has(field.element));
                    if (!changed.length || fields.length > 64) return;
                    const first = changed[0];
                    if (changed.some(field => field.section !== first.section)) return;
                    const values = Object.create(null);
                    for (const field of fields) {
                        if (field.section !== first.section) continue;
                        const value = field.element.value.trim();
                        if (!value || value.length > 256) continue;
                        if (field.type in values && values[field.type] !== value) return;
                        values[field.type] = value;
                    }
                    if (!values['street-address'] && !values['address-line1']) return;
                    send(JSON.stringify({type:'address',id:'submit',url:location.href,action:first.action,values}));
                }, true);
                document.addEventListener('pointerdown', event => {
                    if (event.isTrusted && active?.focused.element === event.target) active = null;
                }, true);
                document.addEventListener('focusin', request, true);
                document.addEventListener('click', request, true);
                document.addEventListener('focusout', event => {
                    if (!active || active.focused.element !== event.target) return;
                    const pending = active;
                    const dismiss = () => {
                        if (active !== pending) return;
                        active = null;
                        send(JSON.stringify({type:'dismiss',id:pending.id,url:location.href}));
                    };
                    if (event.relatedTarget || document.activeElement !== event.target) {
                        dismiss();
                    } else {
                        setTimeout(() => {
                            if (document.activeElement !== pending.focused.element) dismiss();
                        }, 0);
                    }
                }, true);
                channel.addEventListener('message', event => {
                    let data;
                    try { data = JSON.parse(event.data); } catch (_) { return; }
                    if (!active || !data || data.id !== active.id) return;
                    const current = active;
                    active = null;
                    if (document.activeElement !== current.focused.element || !sameField(current.focused,
                        details(current.focused.element))) return;
                    const now = group(current.focused);
                    if (now.length !== current.fields.length || now.some((field, index) => !sameField(field,current.fields[index]))) return;
                    for (const field of now) {
                        const element = field.element;
                        let value = data.values[field.type];
                        if (typeof value !== 'string' || !value || (element !== current.focused.element && element.value)) continue;
                        if (field.type === 'cc-exp' && element instanceof HTMLInputElement && element.type === 'month') {
                            const match = /^(\\d{2})\\/(\\d{4})$/.exec(value);
                            if (!match) continue;
                            value = match[2] + '-' + match[1];
                        } else if (field.type === 'cc-exp-year' && element.maxLength === 2) {
                            value = value.slice(-2);
                        } else if (field.type === 'cc-exp' && element.maxLength === 5) {
                            value = value.slice(0,3) + value.slice(-2);
                        }
                        if (element instanceof HTMLSelectElement) {
                            const options = Array.from(element.options).filter(option => !option.matches(':disabled'));
                            const match = text => text.trim().toLowerCase() === value.toLowerCase();
                            let option = options.find(item => match(item.value)) || options.find(item => match(item.text));
                            if (!option && field.type === 'cc-exp-month') {
                                option = options.find(item => Number(item.text) === Number(value))
                                    || options.find(item => Number(item.value) === Number(value));
                            }
                            if (!option && field.type === 'cc-exp-year') {
                                option = options.find(item => item.value === value.slice(-2));
                            }
                            if (!option) continue;
                            value = option.value;
                        }
                        if (!sameField(field, details(element))) continue;
                        const setter = setters.find(([type]) => element instanceof type);
                        if (!setter) continue;
                        setter[1].call(element, value);
                        element.dispatchEvent(new Event('input',{bubbles:true}));
                        element.dispatchEvent(new Event('change',{bubbles:true}));
                    }
                });
            })();
            """.formatted(new JSONArray(FIELDS));

    private final Supplier<@Nullable PageAutofillDelegate> mDelegate;
    private final Predicate<WebView> mCurrentPage;
    private final Supplier<@Nullable String> mCommittedUrl;
    private final Set<WebView> mAttached = java.util.Collections.newSetFromMap(new WeakHashMap<>());
    private long mLastInteraction = Long.MIN_VALUE;
    private long mGeneration;
    private @Nullable String mActiveRequest;

    WebViewAutofillInteraction(Supplier<@Nullable PageAutofillDelegate> delegate,
            Predicate<WebView> currentPage, Supplier<@Nullable String> committedUrl) {
        mDelegate = delegate;
        mCurrentPage = currentPage;
        mCommittedUrl = committedUrl;
    }

    void attach(WebView view) {
        if (!mAttached.add(view)) return;
        var origins = Set.of("*");
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)) {
                var world = WebViewCompat.getExecutionWorld(view, "vium.autofill");
                WebViewCompat.addWebMessageListener(view, MESSAGE_OBJECT, origins, world, this::onMessage);
                WebViewCompat.addJavaScriptOnEvent(view, SCRIPT, WebViewCompat.INJECTION_EVENT_DOCUMENT_START, origins, world);
            } else if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
                    && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addWebMessageListener(view, MESSAGE_OBJECT, origins, this::onMessage);
                WebViewCompat.addDocumentStartJavaScript(view, SCRIPT, origins);
            }
        } catch (IllegalArgumentException | UnsupportedOperationException unavailable) {
            return;
        }
    }

    void recordUserInteraction() {
        mLastInteraction = SystemClock.elapsedRealtime();
    }

    private record AddressSubmission(String action, Map<String, String> fields, long timestamp) {}

    private @Nullable AddressSubmission mSubmission;

    void onNavigationStarted(String url) {
        var submission = mSubmission;
        invalidate();
        if (submission != null && submission.action().equals(url)) mSubmission = submission;
    }

    void onPageFinished(WebView view, String url) {
        if (!mCurrentPage.test(view) || !url.equals(view.getUrl())) {
            mSubmission = null;
            return;
        }
        onPageFinished(url);
    }

    void onPageFinished(String url) {
        var submission = mSubmission;
        mSubmission = null;
        if (submission == null || !submission.action().equals(url)
                || SystemClock.elapsedRealtime() - submission.timestamp() > 30_000
                || !url.equals(mCommittedUrl.get())) return;
        var delegate = mDelegate.get();
        if (delegate != null) delegate.onAddressSubmitted(submission.fields());
    }

    void invalidate() {
        mSubmission = null;
        mLastInteraction = Long.MIN_VALUE;
        dismiss();
    }

    private void dismiss() {
        mGeneration++;
        mActiveRequest = null;
        var delegate = mDelegate.get();
        if (delegate != null) delegate.onFillDismissed();
    }

    private static @Nullable String secureOrigin(String url) {
        Uri uri = Uri.parse(url);
        if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null) return null;
        return WebViewPermissionRequests.httpOrigin(url, false);
    }

    private boolean isCurrent(BooleanSupplier current, String url, String requestId, long generation) {
        return generation == mGeneration && requestId.equals(mActiveRequest) && current.getAsBoolean()
                && url.equals(mCommittedUrl.get());
    }

    @SuppressWarnings("deprecation")
    private void onMessage(WebView view, WebMessageCompat message, Uri sourceOrigin, boolean mainFrame,
            JavaScriptReplyProxy reply) {
        if (!mainFrame || !mCurrentPage.test(view) || message.getType() != WebMessageCompat.TYPE_STRING) return;
        String page = view.getUrl();
        if (page == null) return;
        accept(message.getData(), sourceOrigin, view.getScale() / view.getResources().getDisplayMetrics().density,
                () -> mCurrentPage.test(view) && page.equals(view.getUrl()) && page.equals(mCommittedUrl.get()),
                reply::postMessage);
    }

    void accept(@Nullable String payload, Uri sourceOrigin, float scale, BooleanSupplier current, Consumer<String> reply) {
        var delegate = mDelegate.get();
        String url = mCommittedUrl.get();
        if (delegate == null || url == null || !current.getAsBoolean() || payload == null || payload.length() > 8192) return;
        String origin = secureOrigin(url);
        if (origin == null || !origin.equals(secureOrigin(sourceOrigin.toString()))) return;
        try {
            var data = new JSONObject(payload);
            String id = data.getString("id");
            if (id.length() > 32 || !url.equals(data.getString("url"))) return;
            if ("dismiss".equals(data.getString("type"))) {
                if (id.equals(mActiveRequest)) dismiss();
                return;
            }
            if (mLastInteraction == Long.MIN_VALUE
                    || SystemClock.elapsedRealtime() - mLastInteraction > INTERACTION_TIMEOUT_MS
                    || !origin.equals(secureOrigin(data.getString("action")))) return;
            if ("address".equals(data.getString("type"))) {
                var submitted = data.getJSONObject("values");
                var fields = new HashMap<String, String>();
                for (String name : FIELDS) {
                    if (name.startsWith("cc-") || !submitted.has(name)) continue;
                    String value = submitted.getString(name).trim();
                    if (!value.isEmpty() && value.length() <= 256) fields.put(name, value);
                }
                mSubmission = new AddressSubmission(
                        data.getString("action"), Map.copyOf(fields), SystemClock.elapsedRealtime());
                return;
            }
            if (!"fill".equals(data.getString("type"))) return;
            String field = data.getString("field");
            if (!FIELDS.contains(field)) return;
            var submittedFields = data.getJSONArray("fields");
            if (submittedFields.length() > FIELDS.size()) return;
            var fields = new HashSet<String>();
            for (int i = 0; i < submittedFields.length(); i++) {
                String type = submittedFields.getString(i);
                if (!FIELDS.contains(type) || type.startsWith("cc-") != field.startsWith("cc-")) return;
                fields.add(type);
            }
            if (!fields.contains(field)) return;
            var rectangle = data.getJSONArray("rect");
            if (rectangle.length() != 4) return;
            var bounds = new RectF((float) rectangle.getDouble(0) * scale,
                    (float) rectangle.getDouble(1) * scale, (float) rectangle.getDouble(2) * scale,
                    (float) rectangle.getDouble(3) * scale);
            if (!Float.isFinite(bounds.left) || !Float.isFinite(bounds.top)
                    || !Float.isFinite(bounds.right) || !Float.isFinite(bounds.bottom) || bounds.isEmpty()) return;
            mActiveRequest = id;
            long generation = ++mGeneration;
            delegate.onFillRequested(new PageAutofillDelegate.FillRequest(url, field, Set.copyOf(fields), bounds, values -> {
                if (!isCurrent(current, url, id, generation)) return;
                try {
                    var result = new JSONObject();
                    var selected = new JSONObject();
                    for (var value : values.entrySet()) {
                        if (fields.contains(value.getKey()) && value.getValue().length() <= 4096) {
                            selected.put(value.getKey(), value.getValue());
                        }
                    }
                    result.put("id", id);
                    result.put("values", selected);
                    reply.accept(result.toString());
                    mActiveRequest = null;
                } catch (JSONException | IllegalStateException unavailable) {
                    return;
                }
            }, () -> isCurrent(current, url, id, generation)));
        } catch (JSONException invalid) {
            return;
        }
    }
}

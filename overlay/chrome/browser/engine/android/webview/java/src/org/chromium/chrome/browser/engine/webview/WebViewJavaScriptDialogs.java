package org.chromium.chrome.browser.engine.webview;

import android.webkit.JsPromptResult;
import android.webkit.JsResult;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PageJavaScriptDialogRequest;
import org.chromium.chrome.browser.engine.PageJavaScriptDialogRequest.Type;
import org.chromium.chrome.browser.engine.PageLoadObserver;

import java.util.function.Supplier;

@NullMarked
final class WebViewJavaScriptDialogs {
    private record Pending(
            Object token,
            PageJavaScriptDialogRequest request,
            @Nullable JsResult result,
            Runnable onCancel) {}

    private record Alert(
            @Nullable String documentUrl, @Nullable String requestingUrl, String message) {}

    private final Supplier<PageLoadObserver> mObserver;
    private @Nullable Pending mPending;
    private @Nullable Alert mDeferredAlert;

    WebViewJavaScriptDialogs(Supplier<PageLoadObserver> observer) {
        mObserver = observer;
    }

    void show(
            Type kind,
            @Nullable String documentUrl,
            @Nullable String requestingUrl,
            String message,
            @Nullable String initialValue,
            @Nullable JsResult result,
            Runnable onCancel) {
        cancel();
        Object token = new Object();
        var request =
                new PageJavaScriptDialogRequest(
                        kind,
                        documentUrl,
                        requestingUrl,
                        message,
                        initialValue,
                        value -> onResult(token, value));
        mPending = new Pending(token, request, result, onCancel);
        mObserver.get().onPageJavaScriptDialogRequested(request);
    }

    void deferAlert(
            @Nullable String documentUrl, @Nullable String url, String message, JsResult result) {
        mDeferredAlert = new Alert(documentUrl, url, message);
        result.confirm();
    }

    void showDeferredAlert() {
        Alert alert = mDeferredAlert;
        if (alert != null && mPending == null) {
            show(
                    Type.ALERT,
                    alert.documentUrl(),
                    alert.requestingUrl(),
                    alert.message(),
                    null,
                    null,
                    () -> {});
        }
    }

    void hideTabDialog() {
        Pending pending = mPending;
        if (pending == null || pending.request().isBeforeUnload()) return;
        var request = pending.request();
        if (request.kind() == Type.ALERT) {
            mDeferredAlert =
                    new Alert(request.documentUrl(), request.requestingUrl(), request.message());
        }
        cancelPending();
    }

    void cancel() {
        mDeferredAlert = null;
        cancelPending();
    }

    private void cancelPending() {
        Pending pending = mPending;
        if (pending == null) return;
        mPending = null;
        disconnect(pending);
        if (pending.result() != null) reply(pending.result(), pending.request().kind(), null);
        mObserver.get().onPageJavaScriptDialogCanceled(pending.request());
    }

    void abandon() {
        mDeferredAlert = null;
        Pending pending = mPending;
        if (pending == null) return;
        mPending = null;
        mObserver.get().onPageJavaScriptDialogCanceled(pending.request());
    }

    private void onResult(Object token, @Nullable String value) {
        Pending pending = mPending;
        if (pending == null || pending.token() != token) return;
        mPending = null;
        if (value == null) disconnect(pending);
        if (pending.result() != null) reply(pending.result(), pending.request().kind(), value);
    }

    private static void disconnect(Pending pending) {
        if (pending.request().isBeforeUnload()) pending.onCancel().run();
    }

    static void reply(JsResult result, Type kind, @Nullable String value) {
        if (value == null && kind != Type.ALERT) {
            result.cancel();
        } else if (value != null && result instanceof JsPromptResult prompt) {
            prompt.confirm(value);
        } else {
            result.confirm();
        }
    }
}

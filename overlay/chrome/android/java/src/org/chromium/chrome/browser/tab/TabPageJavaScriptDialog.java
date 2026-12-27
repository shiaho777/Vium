package org.chromium.chrome.browser.tab;

import android.content.Context;
import android.text.BidiFormatter;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.engine.PageJavaScriptDialogRequest;
import org.chromium.chrome.browser.engine.PageJavaScriptDialogRequest.Type;
import org.chromium.components.javascript_dialogs.JavascriptModalDialog;
import org.chromium.ui.modaldialog.DialogDismissalCause;
import org.chromium.ui.modaldialog.ModalDialogManager;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

@NullMarked
final class TabPageJavaScriptDialog extends JavascriptModalDialog {
    private final PageJavaScriptDialogRequest mRequest;
    private final Consumer<@Nullable String> mResult;

    TabPageJavaScriptDialog(
            Context context,
            PageJavaScriptDialogRequest request,
            Consumer<@Nullable String> result) {
        super(
                title(context, request),
                request.isBeforeUnload()
                        ? context.getString(R.string.beforeunload_messagebox_message)
                        : trimMessage(request.message()),
                request.kind() == Type.PROMPT
                        ? truncate(Objects.toString(request.initialValue(), ""), 2000)
                        : null,
                false,
                switch (request.kind()) {
                    case BEFORE_UNLOAD -> R.string.leave;
                    case BEFORE_RELOAD -> R.string.reload;
                    default -> R.string.ok;
                },
                request.kind() == Type.ALERT ? 0 : R.string.cancel);
        mRequest = request;
        mResult = result;
    }

    boolean isFor(PageJavaScriptDialogRequest request) {
        return mRequest == request;
    }

    void show(Context context, ModalDialogManager manager) {
        show(
                context,
                manager,
                mRequest.isBeforeUnload()
                        ? ModalDialogManager.ModalDialogType.APP
                        : ModalDialogManager.ModalDialogType.TAB);
    }

    void dismiss() {
        dismiss(DialogDismissalCause.DISMISSED_BY_NATIVE);
    }

    @Override
    protected void accept(String promptResult, boolean suppressDialogs) {
        mResult.accept(promptResult);
    }

    @Override
    protected void cancel(boolean buttonClicked, boolean suppressDialogs) {
        mResult.accept(null);
    }

    private static String title(Context context, PageJavaScriptDialogRequest request) {
        if (request.kind() == Type.BEFORE_UNLOAD) {
            return context.getString(R.string.beforeunload_messagebox_title);
        }
        if (request.kind() == Type.BEFORE_RELOAD) {
            return context.getString(R.string.beforereload_messagebox_title);
        }
        String documentUrl = request.documentUrl();
        String requestingUrl = request.requestingUrl();
        Site document = Site.from(documentUrl);
        Site requester = Site.from(requestingUrl);
        if (requester == null
                || (documentUrl != null && documentUrl.regionMatches(true, 0, "data:", 0, 5))) {
            return context.getString(
                    Objects.equals(documentUrl, requestingUrl)
                            ? R.string.javascript_messagebox_title_nonstandard_url
                            : R.string.javascript_messagebox_title_nonstandard_url_iframe);
        }
        return context.getString(
                        requester.equals(document)
                                ? R.string.javascript_messagebox_title
                                : R.string.javascript_messagebox_title_iframe)
                .replace("$1", BidiFormatter.getInstance().unicodeWrap(requester.display()));
    }

    private record Site(String scheme, String host, int port) {
        static @Nullable Site from(@Nullable String url) {
            if (url == null) return null;
            try {
                URI uri = new URI(url);
                String scheme = uri.getScheme();
                if ("blob".equalsIgnoreCase(scheme) || "filesystem".equalsIgnoreCase(scheme)) {
                    uri = new URI(uri.getRawSchemeSpecificPart());
                    scheme = uri.getScheme();
                }
                boolean https = "https".equalsIgnoreCase(scheme);
                String host = uri.getHost();
                if (host == null || (!https && !"http".equalsIgnoreCase(scheme))) return null;
                int port = uri.getPort();
                if (port == (https ? 443 : 80)) port = -1;
                return new Site(https ? "https" : "http", host.toLowerCase(Locale.ROOT), port);
            } catch (URISyntaxException invalidUrl) {
                return null;
            }
        }

        String display() {
            return port == -1 ? host : host + ":" + port;
        }
    }

    private static String trimMessage(String message) {
        int end = -1;
        for (int row = 0; row < 24; row++) {
            end = message.indexOf('\n', end + 1);
            if (end == -1) break;
        }
        return truncate(message, end == -1 ? 2000 : Math.min(end, 2000));
    }

    private static String truncate(String value, int limit) {
        if (value.length() <= limit) return value;
        if (limit > 0 && Character.isHighSurrogate(value.charAt(limit - 1))) limit--;
        return value.substring(0, limit) + "…";
    }
}

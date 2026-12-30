package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public record PageDownloadRequest(
        String url,
        @Nullable String userAgent,
        @Nullable String contentDisposition,
        @Nullable String mimeType,
        long contentLength,
        boolean confirmedGet,
        boolean mayHaveCredentials,
        boolean userGesture,
        @Nullable RequestCookies cookies,
        java.io.@Nullable InputStream response) {
    public PageDownloadRequest(String url, @Nullable String userAgent, @Nullable String contentDisposition,
            @Nullable String mimeType, long contentLength, boolean confirmedGet, boolean mayHaveCredentials,
            boolean userGesture, @Nullable RequestCookies cookies) {
        this(url, userAgent, contentDisposition, mimeType, contentLength, confirmedGet, mayHaveCredentials,
                userGesture, cookies, null);
    }

    public static final class RequestCookies {
        private final String mHeader;

        public RequestCookies(String header) {
            mHeader = header;
        }

        public String header() {
            return mHeader;
        }

        @Override
        public String toString() {
            return "RequestCookies";
        }
    }

    public PageDownloadRequest(
            String url,
            @Nullable String userAgent,
            @Nullable String contentDisposition,
            @Nullable String mimeType,
            long contentLength) {
        this(url, userAgent, contentDisposition, mimeType, contentLength, false, true, false, null);
    }

    public PageDownloadRequest(String url, @Nullable String userAgent,
            @Nullable String contentDisposition, @Nullable String mimeType, long contentLength,
            boolean confirmedGet, boolean mayHaveCredentials, boolean userGesture) {
        this(url, userAgent, contentDisposition, mimeType, contentLength, confirmedGet,
                mayHaveCredentials, userGesture, null);
    }

    public boolean canReplay() {
        return confirmedGet && (!mayHaveCredentials || cookies != null);
    }
}

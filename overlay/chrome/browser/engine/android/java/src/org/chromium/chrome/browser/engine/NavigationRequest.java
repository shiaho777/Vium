package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public final class NavigationRequest {
    public final String url;
    public final int transitionType;
    public final long inputStartTimestamp;
    public final @Nullable String verbatimHeaders;
    public final boolean removeExtraHeadersOnCrossOriginRedirect;
    public final boolean hasOpaqueInitiator;
    private final byte @Nullable [] mPostData;

    public NavigationRequest(
            String url,
            int transitionType,
            long inputStartTimestamp,
            @Nullable String verbatimHeaders,
            byte @Nullable [] postData,
            boolean removeExtraHeadersOnCrossOriginRedirect) {
        this(
                url,
                transitionType,
                inputStartTimestamp,
                verbatimHeaders,
                postData,
                removeExtraHeadersOnCrossOriginRedirect,
                false);
    }

    public NavigationRequest(
            String url,
            int transitionType,
            long inputStartTimestamp,
            @Nullable String verbatimHeaders,
            byte @Nullable [] postData,
            boolean removeExtraHeadersOnCrossOriginRedirect,
            boolean hasOpaqueInitiator) {
        this.url = url;
        this.transitionType = transitionType;
        this.inputStartTimestamp = inputStartTimestamp;
        this.verbatimHeaders = verbatimHeaders;
        this.removeExtraHeadersOnCrossOriginRedirect = removeExtraHeadersOnCrossOriginRedirect;
        this.hasOpaqueInitiator = hasOpaqueInitiator;
        mPostData = postData == null ? null : postData.clone();
    }

    public NavigationRequest withUrlAndTransition(String newUrl, int newTransitionType) {
        return new NavigationRequest(
                newUrl,
                newTransitionType,
                inputStartTimestamp,
                verbatimHeaders,
                mPostData,
                removeExtraHeadersOnCrossOriginRedirect,
                hasOpaqueInitiator);
    }

    public byte @Nullable [] copyPostData() {
        return mPostData == null ? null : mPostData.clone();
    }

    public boolean hasPostData() {
        return mPostData != null;
    }
}

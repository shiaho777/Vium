package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.content_public.browser.LoadUrlParams;
import org.chromium.content_public.browser.navigation_controller.LoadURLType;
import org.chromium.content_public.browser.navigation_controller.UserAgentOverrideOption;
import org.chromium.content_public.common.ResourceRequestBody;
import org.chromium.ui.base.PageTransition;
import org.chromium.url.GURL;
import org.chromium.url.Origin;

@NullMarked
public final class ChromiumNavigationRequest {
    private ChromiumNavigationRequest() {}

    public static @Nullable NavigationRequest fromLoadUrlParams(LoadUrlParams params) {
        String headers = params.getVerbatimHeaders();
        if (headers == null) headers = params.getExtraHeadersString();
        Origin initiator = params.getInitiatorOrigin();
        if ((initiator != null
                    && (!initiator.isOpaque() || !isExternalAppGet(params, headers)))
                || params.getIsRendererInitiated()
                || params.getReferrer() != null
                || params.getHasUserGesture()
                || params.getShouldReplaceCurrentEntry()
                || params.getShouldClearHistoryList()
                || params.getCanLoadLocalResources()
                || params.getUserAgentOverrideOption() != UserAgentOverrideOption.INHERIT
                || params.getDataUrlAsString() != null
                || params.getBaseUrl() != null
                || params.getVirtualUrlForSpecialCases() != null
                || params.getAdditionalNavigationParams() != null
                || params.getNavigationUIDataSupplier() != null
                || params.hasNavigationHandleUserData()
                || params.getIsPdf()
                || params.getInternalScrollToTextFragment() != null) {
            return null;
        }
        int type = params.getLoadUrlType();
        ResourceRequestBody body = params.getPostData();
        byte[] postData = body == null ? null : body.copyHttpBody();
        if ((type != LoadURLType.DEFAULT && type != LoadURLType.HTTP_POST)
                || (postData == null && (body != null || type == LoadURLType.HTTP_POST))) {
            return null;
        }
        if (postData != null && (headers == null || headers.trim().isEmpty())) return null;
        return new NavigationRequest(
                params.getUrl(),
                params.getTransitionType(),
                params.getInputStartTimestamp(),
                headers,
                postData,
                params.getRemoveExtraHeadersOnCrossOriginRedirect(),
                initiator != null);
    }

    private static boolean isExternalAppGet(LoadUrlParams params, @Nullable String headers) {
        if ((params.getTransitionType() & PageTransition.FROM_API) == 0
                || params.getLoadUrlType() != LoadURLType.DEFAULT
                || params.getPostData() != null
                || (headers != null && !headers.isBlank())) {
            return false;
        }
        GURL url = new GURL(params.getUrl());
        return url.isValid() && ("http".equals(url.getScheme()) || "https".equals(url.getScheme()));
    }

    public static LoadUrlParams toLoadUrlParams(NavigationRequest request) {
        LoadUrlParams params = new LoadUrlParams(request.url, request.transitionType);
        if (request.hasOpaqueInitiator) params.setInitiatorOrigin(Origin.createOpaqueOrigin());
        params.setVerbatimHeaders(request.verbatimHeaders);
        params.setRemoveExtraHeadersOnCrossOriginRedirect(
                request.removeExtraHeadersOnCrossOriginRedirect);
        if (request.inputStartTimestamp != 0) {
            params.setInputStartTimestamp(request.inputStartTimestamp);
        }
        byte[] postData = request.copyPostData();
        if (postData != null && postData.length != 0) {
            params.setPostData(ResourceRequestBody.createFromBytes(postData));
        }
        return params;
    }
}

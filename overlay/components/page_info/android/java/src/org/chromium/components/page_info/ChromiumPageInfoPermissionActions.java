package org.chromium.components.page_info;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.components.browser_ui.site_settings.SingleWebsiteSettings;
import org.chromium.components.browser_ui.site_settings.SiteDataCleaner;
import org.chromium.components.browser_ui.site_settings.WebsiteAddress;
import org.chromium.components.browser_ui.site_settings.WebsitePermissionsFetcher;
import org.chromium.components.browser_ui.site_settings.WebsitePreferenceBridge;
import org.chromium.components.content_settings.ContentSetting;
import org.chromium.components.content_settings.ContentSettingsType;
import org.chromium.components.embedder_support.util.Origin;
import org.chromium.components.permissions.PermissionUtil;
import org.chromium.content_public.browser.BrowserContextHandle;
import org.chromium.content_public.browser.WebContents;
import org.chromium.ui.base.WindowAndroid;
import org.chromium.url.GURL;

@NullMarked
public final class ChromiumPageInfoPermissionActions
        implements PageInfoPermissionsController.PermissionActions {
    private final WebContents mWebContents;
    private final GURL mPageUrl;
    private final PageInfoControllerDelegate mDelegate;

    public ChromiumPageInfoPermissionActions(
            WebContents webContents, GURL pageUrl, PageInfoControllerDelegate delegate) {
        mWebContents = webContents;
        mPageUrl = pageUrl;
        mDelegate = delegate;
    }

    @Override
    public @Nullable WindowAndroid getWindow() {
        return mWebContents.getTopLevelNativeWindow();
    }

    @Override
    public void resolveNotification(@ContentSetting int setting) {
        boolean resolved =
                PermissionUtil.resolveNotificationsPermissionRequest(
                        mWebContents, mPageUrl, setting);
        if (!resolved && setting == ContentSetting.ALLOW) {
            WebsitePreferenceBridge.setContentSettingDefaultScope(
                    mDelegate.getBrowserContext(),
                    ContentSettingsType.NOTIFICATIONS,
                    mPageUrl,
                    mPageUrl,
                    ContentSetting.ALLOW);
        }
    }

    @Override
    public void dismissNotification() {
        PermissionUtil.dismissNotificationsPermissionRequest(mWebContents, mPageUrl);
    }

    @Override
    public void resetPermissions(Runnable onReset) {
        BrowserContextHandle browserContext = mDelegate.getBrowserContext();
        var fetcher = new WebsitePermissionsFetcher(mDelegate.getSiteSettingsDelegate());
        String origin = Origin.createOrThrow(mPageUrl.getSpec()).toString();
        WebsiteAddress address = WebsiteAddress.create(origin);
        assert address != null;
        fetcher.fetchAllPreferences(
                sites -> {
                    var site =
                            SingleWebsiteSettings.mergePermissionAndStorageInfoForTopLevelOrigin(
                                    address, sites);
                    SiteDataCleaner.resetPermissions(browserContext, site);
                    onReset.run();
                });
    }
}

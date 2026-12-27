package org.chromium.chrome.browser.local;

import android.graphics.Bitmap;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.chromium.chrome.R;
import org.chromium.chrome.browser.ChromeTabbedActivity;
import org.chromium.chrome.browser.engine.NavigationRequest;
import org.chromium.chrome.browser.engine.PageLoadObserver;
import org.chromium.chrome.browser.engine.PageSession;
import org.chromium.chrome.browser.engine.PrimaryPageNavigation;
import org.chromium.chrome.browser.init.ChromeBrowserInitializer;
import org.chromium.chrome.browser.site_settings.ChromeSiteSettingsDelegate;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabLaunchType;
import org.chromium.components.browser_ui.site_settings.WebsitePreferenceBridge;
import org.chromium.components.content_settings.ContentSetting;
import org.chromium.components.content_settings.ContentSettingsType;
import org.chromium.components.embedder_support.util.UrlUtilities;
import org.chromium.components.url_formatter.SchemeDisplay;
import org.chromium.components.url_formatter.UrlFormatter;
import org.chromium.ui.base.PageTransition;
import org.chromium.url.GURL;

import java.util.concurrent.CompletableFuture;

final class LinkPreview extends LinearLayout implements PageLoadObserver {
    private final ChromeTabbedActivity mActivity;
    private final BottomSheetDialog mSheet;
    private final Tab mSource;
    private final TextView mTitle;
    private final TextView mOrigin;
    private final ImageView mIcon;
    private final ProgressBar mProgress;
    private final View mOpen;
    private final FrameLayout mPage;
    private PageSession mSession;
    private boolean mExpanded;
    private GURL mTarget;

    static boolean allowed(GURL url) {
        return url.isValid() && UrlUtilities.isHttpOrHttps(url)
                && url.getUsername().isEmpty() && url.getPassword().isEmpty();
    }

    static void show(ChromeTabbedActivity activity, BottomSheetDialog sheet, Tab source, GURL url) {
        if (activity.getActivityTab() != source || source.isOffTheRecord() || source.isClosing()
                || source.isDestroyed() || !source.isUserInteractable() || !allowed(url)) return;
        var preview = new LinkPreview(activity, sheet, source);
        sheet.setContentView(preview);
        sheet.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        preview.load(url);
    }

    private LinkPreview(ChromeTabbedActivity activity, BottomSheetDialog sheet, Tab source) {
        super(activity);
        mActivity = activity;
        mSheet = sheet;
        mSource = source;
        setOrientation(VERTICAL);
        LayoutInflater.from(activity).inflate(R.layout.sheet_tab_toolbar, this, true);
        mTitle = findViewById(R.id.title);
        mOrigin = findViewById(R.id.origin);
        mOrigin.setTextDirection(TEXT_DIRECTION_LTR);
        mIcon = findViewById(R.id.favicon);
        mProgress = findViewById(R.id.progress_bar);
        mOpen = findViewById(R.id.open_in_new_tab);
        mOpen.setVisibility(VISIBLE);
        mOpen.setOnClickListener(v -> openTab());
        findViewById(R.id.security_icon).setVisibility(GONE);
        findViewById(R.id.shadow).setVisibility(GONE);
        findViewById(R.id.close).setOnClickListener(v -> sheet.dismiss());
        OnClickListener expand = v -> {
            mExpanded = !mExpanded;
            requestLayout();
        };
        findViewById(R.id.drag_handlebar).setOnClickListener(expand);
        findViewById(R.id.page_info).setOnClickListener(expand);
        mPage = new FrameLayout(activity);
        addView(mPage, new LayoutParams(-1, 0, 1));
    }

    @Override
    protected void onMeasure(int width, int height) {
        int available = MeasureSpec.getSize(height);
        int size = Math.round(available * (mExpanded ? 0.96f : 0.72f));
        super.onMeasure(width, MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY));
    }

    private void load(GURL url) {
        showTarget(url);
        var factories = ChromeBrowserInitializer.getInstance().getPageSessionFactories();
        if (factories == null) {
            onPageLoadFailed(url.getSpec());
            return;
        }
        var profile = mSource.getProfile();
        var session = factories.apply(profile).create(mActivity, view -> {
            if (mPage.getChildCount() > 0) mPage.getChildAt(0).setNestedScrollingEnabled(false);
            mPage.removeAllViews();
            if (view != null) {
                view.setNestedScrollingEnabled(true);
                mPage.addView(view, new FrameLayout.LayoutParams(-1, -1));
            }
        }, this);
        mSession = session;
        session.setPageContentPolicy(address -> {
            GURL site = new GURL(address);
            return allowed(site) && WebsitePreferenceBridge.getContentSetting(
                    profile, ContentSettingsType.JAVASCRIPT, site, site) == ContentSetting.ALLOW;
        }, address -> false);
        session.setThirdPartyCookiePolicy(address -> !ChromeSiteSettingsDelegate
                .getThirdPartyCookieStatus(profile, new GURL(address)).blocked());
        session.setExternalNavigationInterceptor(request -> !allowed(new GURL(request.url())));
        session.startInteractionTracking();
        var request = new NavigationRequest(url.getSpec(), PageTransition.LINK, 0, null, null, true);
        if (!session.canNavigate(request)) {
            onPageLoadFailed(url.getSpec());
            return;
        }
        session.prepareNewPage(false, true).attach();
        session.navigate(request);
    }

    private void showTarget(GURL url) {
        mTarget = allowed(url) ? url : null;
        mOpen.setEnabled(mTarget != null);
        mOrigin.setText(mTarget == null ? "" : UrlFormatter.formatUrlForSecurityDisplay(url, SchemeDisplay.SHOW));
        mTitle.setText(R.string.contextmenu_open_in_ephemeral_tab);
        mIcon.setImageDrawable(null);
    }

    private void openTab() {
        var session = mSession;
        if (session == null || !mOpen.isEnabled() || mTarget == null
                || mActivity.getActivityTab() != mSource
                || mSource.isClosing() || mSource.isDestroyed() || mSource.isOffTheRecord()) return;
        var model = mActivity.getCurrentTabModel();
        if (model.getProfile() != mSource.getProfile() || model.indexOf(mSource) < 0) return;
        var factory = session.getPreviewTabFactory(this);
        mOpen.setEnabled(false);
        var membership = new CompletableFuture<Boolean>();
        var tab = factory == null ? null : model.getTabCreator().createTabWithPageSession(
                mSource, TabLaunchType.FROM_LONGPRESS_FOREGROUND, factory, membership);
        if (tab == null) {
            membership.complete(false);
            mOpen.setEnabled(mTarget != null);
            Toast.makeText(mActivity, R.string.vium_preview_tab_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        mSession = null;
        membership.complete(true);
        if (mSheet.isShowing()) mSheet.dismiss();
    }

    @Override
    public void onPageLoadStarted(String url) {
        showTarget(new GURL(url));
        mProgress.setProgress(0);
        mProgress.setVisibility(VISIBLE);
    }

    @Override
    public void onPrimaryNavigationFinished(PrimaryPageNavigation navigation) {
        if (navigation.committed() && !navigation.failed() && !navigation.errorPage()) {
            var url = new GURL(navigation.url());
            if (!url.equals(mTarget)) showTarget(url);
        }
    }

    @Override
    public void onPageLoadProgressChanged(float progress) {
        mProgress.setProgress(Math.round(progress * 100));
    }

    @Override
    public void onPageTitleChanged(String title) {
        if (!title.isBlank()) mTitle.setText(title);
    }

    @Override
    public void onPageFaviconChanged(String url, Bitmap favicon) {
        if (mTarget != null && mTarget.getSpec().equals(url)) mIcon.setImageBitmap(favicon);
    }

    @Override
    public void onPageLoadFinished(String url) {
        mProgress.setVisibility(INVISIBLE);
    }

    @Override
    public void onPageLoadFailed(String url) {
        mProgress.setVisibility(INVISIBLE);
        mTitle.setText(R.string.vium_preview_failed);
    }

    @Override
    public void onPageLoadFailedOffline(String url) {
        onPageLoadFailed(url);
    }

    @Override
    public boolean suppressPageJavaScriptDialogs() {
        return true;
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (mSession != null) mSession.setVisibility(visibility == VISIBLE
                ? PageSession.PageVisibility.VISIBLE : PageSession.PageVisibility.HIDDEN);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mSession != null) {
            mSession.close();
            mSession = null;
        }
        super.onDetachedFromWindow();
    }
}

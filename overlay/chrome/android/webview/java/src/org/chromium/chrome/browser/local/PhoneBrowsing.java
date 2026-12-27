package org.chromium.chrome.browser.local;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.widget.ImageViewCompat;
import androidx.preference.PreferenceFragmentCompat;

import org.chromium.chrome.R;
import org.chromium.chrome.browser.ActivityTabProvider.ActivityTabTabObserver;
import org.chromium.chrome.browser.ChromeTabbedActivity;
import org.chromium.chrome.browser.engine.webview.WebViewPageStateCodec;
import org.chromium.chrome.browser.lifecycle.DestroyObserver;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabLaunchType;
import org.chromium.chrome.browser.tab.TabStateAttributes;
import org.chromium.chrome.browser.tab.TabStateExtractor;
import org.chromium.chrome.browser.tabmodel.TabGroupMergeNotificationType;
import org.chromium.chrome.browser.tabmodel.TabModelUtils;
import org.chromium.chrome.browser.toolbar.ToolbarPositionController;
import org.chromium.chrome.browser.toolbar.ToolbarPositionController.ToolbarPositionAndSource;
import org.chromium.chrome.browser.toolbar.settings.AddressBarPreference;
import org.chromium.chrome.browser.toolbar.top.ToolbarPhone;
import org.chromium.chrome.browser.ui.messages.snackbar.Snackbar;
import org.chromium.chrome.browser.ui.messages.snackbar.SnackbarManager.SnackbarController;
import org.chromium.components.browser_ui.settings.ChromeSwitchPreference;
import org.chromium.url.GURL;

import java.util.List;

final class PhoneBrowsing extends ActivityTabTabObserver
        implements DestroyObserver, SnackbarController, SharedPreferences.OnSharedPreferenceChangeListener {
    private static final String CLASSIC = "vium_classic_layout";
    private static final String CLASSIC_TOP = "classic_top";
    private static final String PHONE_TOP = "phone_top";
    private final ChromeTabbedActivity mActivity;
    private final ToolbarPhone mToolbar;
    private final TextView mKeep;
    private final SharedPreferences mPrefs;
    private boolean mReturning;

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("vium_phone", Context.MODE_PRIVATE);
    }

    private static void selectLayout(SharedPreferences prefs, boolean classic) {
        boolean top = AddressBarPreference.isToolbarConfiguredToShowOnTop();
        boolean target = prefs.getBoolean(classic ? CLASSIC_TOP : PHONE_TOP, classic);
        prefs.edit().putBoolean(classic ? PHONE_TOP : CLASSIC_TOP, top)
                .putBoolean(CLASSIC, classic).apply();
        if (target != top) {
            AddressBarPreference.setToolbarPositionAndSource(target
                    ? ToolbarPositionAndSource.TOP_SETTINGS
                    : ToolbarPositionAndSource.BOTTOM_SETTINGS);
        }
    }

    static void addSetting(PreferenceFragmentCompat fragment) {
        Context context = fragment.requireContext();
        if (!ToolbarPositionController.isToolbarPositionCustomizationEnabled(context, false)) return;
        var prefs = prefs(context);
        var toggle = new ChromeSwitchPreference(context);
        toggle.setKey(CLASSIC);
        toggle.setPersistent(false);
        toggle.setOrder(2);
        toggle.setTitle(R.string.vium_classic_layout);
        toggle.setSummaryOn(R.string.vium_classic_on);
        toggle.setSummaryOff(R.string.vium_classic_off);
        toggle.setChecked(prefs.getBoolean(CLASSIC, false));
        toggle.setOnPreferenceChangeListener((pref, value) -> {
            selectLayout(prefs, (Boolean) value);
            return true;
        });
        fragment.getPreferenceScreen().addPreference(toggle);
    }

    static void attach(ChromeTabbedActivity activity) {
        if (!(activity.findViewById(R.id.toolbar) instanceof ToolbarPhone toolbar)
                || !ToolbarPositionController.isToolbarPositionCustomizationEnabled(activity, false)
                || toolbar.findViewWithTag(CLASSIC) != null) return;
        var prefs = prefs(activity);
        if (!prefs.contains(CLASSIC)) selectLayout(prefs, false);
        new PhoneBrowsing(activity, toolbar, prefs);
    }

    private PhoneBrowsing(ChromeTabbedActivity activity, ToolbarPhone toolbar, SharedPreferences prefs) {
        super(activity.getActivityTabProvider());
        mActivity = activity;
        mToolbar = toolbar;
        mPrefs = prefs;
        LinearLayout buttons = toolbar.findViewById(R.id.toolbar_buttons);
        ImageView home = toolbar.findViewById(R.id.home_button);
        mKeep = new TextView(toolbar.getContext()) {
            @Override
            protected void onDraw(android.graphics.Canvas canvas) {
                var tint = ImageViewCompat.getImageTintList(home);
                if (tint != null && tint != getTextColors()) setTextColor(tint);
                super.onDraw(canvas);
            }
        };
        mKeep.setTag(CLASSIC);
        mKeep.setText(R.string.vium_keep);
        mKeep.setContentDescription(activity.getString(R.string.vium_keep_back));
        mKeep.setTooltipText(mKeep.getContentDescription());
        mKeep.setGravity(Gravity.CENTER);
        mKeep.setSingleLine();
        mKeep.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        int dp = Math.round(mKeep.getResources().getDisplayMetrics().density * 4);
        mKeep.setMinWidth(12 * dp);
        mKeep.setPadding(dp, 0, dp, 0);
        TypedValue ripple = new TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,
                ripple, true)) mKeep.setBackgroundResource(ripple.resourceId);
        mKeep.setOnClickListener(v -> keepAndReturn());
        buttons.addView(mKeep, 0, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT));
        activity.getLifecycleDispatcher().register(this);
        prefs.registerOnSharedPreferenceChangeListener(this);
        TabModelUtils.runOnTabStateInitialized(activity.getTabModelSelector(), selector -> update());
    }

    private boolean enabled() {
        return !mPrefs.getBoolean(CLASSIC, false);
    }

    private boolean canKeep(Tab tab) {
        if (tab == null || mReturning || !enabled() || tab.isDestroyed() || tab.isClosing()
                || tab.isOffTheRecord() || tab.isNativePage() || tab.isLoading()
                || !tab.canGoBack() || tab.getTabHasSensitiveContent()
                || !mActivity.getTabModelSelector().isTabStateInitialized()) return false;
        var page = tab.getPageSession();
        if (page.isShowingReaderPage() || page.hasCommittedCertificateError()
                || !page.canSaveRecentOfflinePage()) return false;
        String previous = tab.getPreviousNavigationUrl();
        return previous != null && (previous.startsWith("https://") || previous.startsWith("http://"))
                && !previous.equals(tab.getUrl().getSpec());
    }

    private void update() {
        Tab tab = mActivity.getActivityTabProvider().get();
        boolean active = enabled() && tab != null && !tab.isDestroyed() && !tab.isNativePage();
        mToolbar.setShowNavigationBackButton(active && tab.canGoBack());
        mKeep.setVisibility(canKeep(tab) ? View.VISIBLE : View.GONE);
    }

    private void keepAndReturn() {
        Tab tab = mActivity.getActivityTabProvider().get();
        if (!canKeep(tab)) return;
        var tracker = tab.getPageSession().startInteractionTracking();
        if (tracker != null && tracker.hadFormInteractionInCurrentPage()) {
            Toast.makeText(mActivity, R.string.vium_keep_form, Toast.LENGTH_SHORT).show();
            return;
        }
        var model = mActivity.getCurrentTabModel();
        int index = model.indexOf(tab);
        if (index < 0 || TabModelUtils.getCurrentTab(model) != tab) return;
        mReturning = true;
        mKeep.setVisibility(View.GONE);
        var state = TabStateExtractor.from(tab);
        Tab kept = null;
        if (state != null && WebViewPageStateCodec.canKeep(state.contentsState, tab.getUrl().getSpec())) {
            state.parentId = tab.getId();
            state.openerAppId = null;
            state.extraData = null;
            state.tabLaunchTypeAtCreation = TabLaunchType.FROM_LONGPRESS_BACKGROUND;
            state.isPinned = false;
            kept = model.getTabCreator().createFrozenTab(
                    state, Tab.INVALID_TAB_ID, index + 1, TabLaunchType.FROM_RESTORE);
        }
        if (kept == null || model.indexOf(kept) < 0) {
            mReturning = false;
            update();
            Toast.makeText(mActivity, R.string.vium_keep_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        if (tab.getTabGroupId() == null && !tab.getIsPinned() && tab.getSplitTabId() == null) {
            model.mergeListOfTabsToGroup(List.of(kept), tab, TabGroupMergeNotificationType.DONT_NOTIFY);
        }
        TabStateAttributes.setDirty(kept);
        if (mActivity.getActivityTab() == tab && tab.canGoBack()) tab.goBack();
        mActivity.getSnackbarManager().showSnackbar(
                Snackbar.make(mActivity.getString(R.string.vium_kept), this, Snackbar.TYPE_ACTION,
                                Snackbar.UMA_UNKNOWN)
                        .setAction(mActivity.getString(R.string.vium_show_kept), kept.getId()));
    }

    @Override
    public void onAction(Object data) {
        var model = mActivity.getCurrentTabModel();
        if (data instanceof Integer id && !model.isIncognito()) {
            int index = TabModelUtils.getTabIndexById(model, id);
            if (index >= 0) TabModelUtils.setIndex(model, index);
        }
    }

    @Override
    protected void onObservingDifferentTab(Tab tab) {
        mReturning = false;
        if (tab != null && enabled() && !tab.isOffTheRecord()) {
            tab.getPageSession().startInteractionTracking();
        }
        update();
    }

    @Override
    public void onLoadStarted(Tab tab, boolean different) {
        mKeep.setVisibility(View.GONE);
    }

    @Override
    public void onLoadStopped(Tab tab, boolean different) {
        mReturning = false;
        update();
    }

    @Override
    public void onPageLoadFinished(Tab tab, GURL url) {
        mReturning = false;
        update();
    }

    @Override
    public void onUrlUpdated(Tab tab) {
        update();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (CLASSIC.equals(key)) onObservingDifferentTab(mActivity.getActivityTabProvider().get());
    }

    @Override
    public void onDestroy() {
        mPrefs.unregisterOnSharedPreferenceChangeListener(this);
        destroy();
    }
}

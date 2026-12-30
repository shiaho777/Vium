package org.chromium.chrome.browser.local;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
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
import org.chromium.chrome.browser.toolbar.menu_button.MenuButton;
import org.chromium.chrome.browser.toolbar.settings.AddressBarPreference;
import org.chromium.chrome.browser.toolbar.top.ToolbarPhone;
import org.chromium.chrome.browser.ui.messages.snackbar.Snackbar;
import org.chromium.chrome.browser.ui.messages.snackbar.SnackbarManager.SnackbarController;
import org.chromium.components.browser_ui.settings.ChromeSwitchPreference;
import org.chromium.url.GURL;

import java.util.List;

public final class PhoneBrowsing extends ActivityTabTabObserver
        implements DestroyObserver, SnackbarController, SharedPreferences.OnSharedPreferenceChangeListener {
    static final String STYLE = "style_";
    static final String CLASSIC = "vium_classic_layout";
    private static final String CLASSIC_TOP = "classic_top";
    private static final String PHONE_TOP = "phone_top";
    private final ChromeTabbedActivity mActivity;
    private final ToolbarPhone mToolbar;
    private final TextView mKeep;
    private final ImageButton mPinned;
    private final MenuButton mMenu;
    private final LinearLayout mButtons;
    private final View.OnClickListener mShowMenu;
    private final View.OnLongClickListener mHoldMenu;
    private final SharedPreferences mPrefs;
    private boolean mReturning;

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("vium_phone", Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context context) {
        return ToolbarPositionController.isToolbarPositionCustomizationEnabled(context, false)
                && !prefs(context).getBoolean(CLASSIC, false);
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
        var style = new org.chromium.components.browser_ui.settings.ChromeBasePreference(context);
        style.setTitle(R.string.vium_style);
        style.setSummary(R.string.vium_style_hint);
        style.setPersistent(false);
        style.setOrder(3);
        style.setOnPreferenceClickListener(pref -> {
            customize(context);
            return true;
        });
        fragment.getPreferenceScreen().addPreference(style);
    }

    private static void customize(Context context) {
        var prefs = prefs(context);
        String[] flags = {"back","keep","menu","hints","keep_first"};
        String[] choices = {"columns","size","distance","recent","palette"};
        int[][] values = {{2,3,4,5,6},{90,100,110,120},{24,32,40,56,72},{0,1,2,3,4,6,8},{0,1,2,3,4,5}};
        int[] defaults = {4,100,40,2,0};
        String[] suffix = {"","%"," dp","",""};
        int[] palettes = {R.string.vium_color_system,R.string.vium_color_mono,R.string.vium_color_blue,
                R.string.vium_color_green,R.string.vium_color_violet,R.string.vium_color_rose};
        int[] titles = {R.string.vium_style_back,R.string.vium_keep_back,R.string.vium_style_menu,
                R.string.vium_style_hints,R.string.vium_keep_first,R.string.vium_style_columns,
                R.string.vium_style_size,R.string.vium_style_distance,R.string.vium_style_recent,R.string.vium_style_accent,
                R.string.vium_reset_options};
        String[] labels = new String[titles.length];
        for (int i = 0; i < titles.length; ++i) {
            labels[i] = context.getString(titles[i]);
            int n = i - flags.length;
            if (n < 0 && prefs.getBoolean(STYLE + flags[i],true)) labels[i] = "✓  " + labels[i];
            if (n >= 0 && n < choices.length) {
                int value = prefs.getInt(STYLE + choices[n],defaults[n]);
                labels[i] += " · " + ("palette".equals(choices[n]) && value >= 0 && value < palettes.length
                        ? context.getString(palettes[value]) : value + suffix[n]);
            }
        }
        new androidx.appcompat.app.AlertDialog.Builder(context).setTitle(R.string.vium_style)
                .setItems(labels,(dialog,index) -> {
                    int n = index - flags.length;
                    if (n < 0) {
                        String key = STYLE + flags[index];
                        prefs.edit().putBoolean(key,!prefs.getBoolean(key,true)).apply();
                    } else if (n < choices.length) {
                        String[] options = new String[values[n].length];
                        int selected = -1;
                        for (int i = 0; i < options.length; ++i) {
                            options[i] = "palette".equals(choices[n])
                                    ? context.getString(palettes[i]) : values[n][i] + suffix[n];
                            if (values[n][i] == prefs.getInt(STYLE + choices[n],defaults[n])) selected = i;
                        }
                        new androidx.appcompat.app.AlertDialog.Builder(context).setTitle(titles[index])
                                .setSingleChoiceItems(options,selected,(picker,i) -> {
                                    prefs.edit().putInt(STYLE + choices[n],values[n][i]).apply();
                                    picker.dismiss();
                                    customize(context);
                                }).show();
                        return;
                    } else {
                        var edit = prefs.edit();
                        for (String flag : flags) edit.remove(STYLE + flag);
                        for (String choice : choices) edit.remove(STYLE + choice);
                        edit.apply();
                    }
                    customize(context);
                }).setNegativeButton(android.R.string.cancel,null).show();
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
        mShowMenu = v -> QuickActions.show(activity);
        mHoldMenu = v -> {
            var action = PhoneGestures.Slot.HOLD.get(prefs);
            if (action != null && action.available(activity.getActivityTab())) action.run(activity);
            else QuickActions.showFullMenu(activity);
            return true;
        };
        mToolbar = toolbar;
        mPrefs = prefs;
        mButtons = toolbar.findViewById(R.id.toolbar_buttons);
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
        mButtons.addView(mKeep, 0, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT));
        mMenu = mButtons.findViewById(R.id.menu_button_wrapper);
        mPinned = new ImageButton(toolbar.getContext()) {
            @Override
            protected void onDraw(android.graphics.Canvas canvas) {
                var tint = ImageViewCompat.getImageTintList(home);
                if (tint != getImageTintList()) setImageTintList(tint);
                super.onDraw(canvas);
            }
        };
        mPinned.setVisibility(View.GONE);
        if (ripple.resourceId != 0) mPinned.setBackgroundResource(ripple.resourceId);
        mPinned.setPadding(0, 0, 0, 0);
        mButtons.addView(mPinned, 1, new LinearLayout.LayoutParams(12 * dp, -1));
        mButtons.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight,
                oldBottom) -> {
            if (left != oldLeft || right != oldRight) updatePinned();
        });
        activity.getLifecycleDispatcher().register(this);
        prefs.registerOnSharedPreferenceChangeListener(this);
        TabModelUtils.runOnTabStateInitialized(activity.getTabModelSelector(), selector -> {
            if (mActivity.isDestroyed()) return;
            update();
            PhoneGestures.install(activity);
        });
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
        mToolbar.setShowNavigationBackButton(active && mPrefs.getBoolean(STYLE + "back",true) && tab.canGoBack());
        int keepIndex = mButtons.indexOfChild(mKeep);
        int pinIndex = mButtons.indexOfChild(mPinned);
        if (keepIndex >= 0 && pinIndex >= 0 && (keepIndex < pinIndex) != mPrefs.getBoolean(STYLE + "keep_first",true)) {
            var layout = mKeep.getLayoutParams();
            mButtons.removeView(mKeep);
            mButtons.addView(mKeep,pinIndex,layout);
        }
        mKeep.setVisibility(mPrefs.getBoolean(STYLE + "keep",true) && canKeep(tab) ? View.VISIBLE : View.GONE);
        boolean quick = enabled() && mPrefs.getBoolean(STYLE + "menu",true) && tab != null && !tab.isDestroyed() && !tab.isOffTheRecord();
        mMenu.setMenuClickListener(quick ? mShowMenu : null);
        mMenu.getImageButton().setOnLongClickListener(quick ? mHoldMenu : null);
        mMenu.getImageButton().setLongClickable(quick);
        View container = mActivity.findViewById(R.id.bottom_app_bar_container);
        View bottomMenu = container == null ? null : container.findViewById(R.id.menu_button);
        if (bottomMenu != null) {
            bottomMenu.setOnClickListener(quick ? mShowMenu : v -> QuickActions.showFullMenu(mActivity));
            bottomMenu.setOnLongClickListener(quick ? mHoldMenu : null);
            bottomMenu.setLongClickable(quick);
        }
        updatePinned();
    }

    private void updatePinned() {
        int available = mToolbar.getMeasuredWidth() - mPinned.getLayoutParams().width;
        for (int i = 0; i < mButtons.getChildCount(); i++) {
            View button = mButtons.getChildAt(i);
            if (button != mPinned && button.getVisibility() != View.GONE) {
                available -= button.getMeasuredWidth();
            }
        }
        float density = mToolbar.getResources().getDisplayMetrics().density;
        QuickActions.bindButton(mActivity, mPinned, enabled()
                && mActivity.getActivityTabProvider().get() != null && available >= (48 + 120) * density);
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
        update();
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
        if (QuickOrder.PREF.equals(key) || (key != null && key.startsWith(STYLE))) update();
    }

    @Override
    public void onDestroy() {
        mPrefs.unregisterOnSharedPreferenceChangeListener(this);
        mMenu.setMenuClickListener(null);
        mMenu.getImageButton().setOnLongClickListener(null);
        destroy();
    }
}

package org.chromium.chrome.browser.local;

import android.content.ClipData;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.widget.NestedScrollView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.chromium.base.ContextUtils;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.ChromeTabbedActivity;
import org.chromium.chrome.browser.incognito.IncognitoUtils;
import org.chromium.chrome.browser.lifecycle.DestroyObserver;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tabmodel.TabModelUtils;
import org.chromium.chrome.browser.toolbar.ToolbarPositionController;
import org.chromium.chrome.browser.translate.TranslateUtils;
import org.chromium.components.browser_ui.styles.SemanticColorUtils;
import org.chromium.components.embedder_support.util.UrlUtilities;

import java.util.ArrayList;
import java.util.List;

final class QuickActions extends LinearLayout implements SharedPreferences.OnSharedPreferenceChangeListener {
    private enum Action {
        BOOKMARKS(R.id.all_bookmarks_menu_id, R.string.menu_bookmarks, R.drawable.ic_star_filled_24dp),
        HISTORY(R.id.open_history_menu_id, R.string.menu_history, R.drawable.ic_history_24dp),
        DOWNLOADS(R.id.downloads_menu_id, R.string.menu_downloads, R.drawable.ic_download_done_24dp),
        NEW_TAB(R.id.new_tab_menu_id, R.string.menu_new_tab, R.drawable.ic_add_box_rounded_corner),
        FIND(R.id.find_in_page_id, R.string.menu_find_in_page, R.drawable.ic_find_in_page),
        TRANSLATE(R.id.translate_id, R.string.menu_translate, R.drawable.ic_translate),
        SHARE(R.id.share_menu_id, R.string.menu_share_page, R.drawable.ic_share_white_24dp),
        RELOAD(R.id.reload_menu_id, R.string.refresh, R.drawable.ic_refresh_24dp),
        READING_LIST(R.id.show_reading_list_menu_id, R.string.menu_reading_list, R.drawable.ic_reading_list_folder_24dp),
        RECENT(R.id.recent_tabs_menu_id, R.string.menu_recent_tabs, R.drawable.ic_recent_tabs_bulk_20dp),
        INCOGNITO(R.id.new_incognito_tab_menu_id, R.string.menu_new_incognito_tab, R.drawable.ic_incognito),
        SETTINGS(R.id.preferences_id, R.string.menu_settings, R.drawable.settings_cog);

        final int command;
        final int title;
        final int icon;

        Action(int command, int title, int icon) {
            this.command = command;
            this.title = title;
            this.icon = icon;
        }

        boolean available(Tab tab) {
            if (tab == null || tab.isDestroyed() || tab.isClosing() || tab.isOffTheRecord()) return false;
            return switch (this) {
                case INCOGNITO -> IncognitoUtils.isIncognitoModeEnabled(tab.getProfile());
                case TRANSLATE -> TranslateUtils.canTranslateCurrentTab(tab);
                case FIND, SHARE, RELOAD -> !tab.isNativePage() && UrlUtilities.isHttpOrHttps(tab.getUrl());
                default -> true;
            };
        }

        boolean pageOnly() {
            return this == FIND || this == TRANSLATE || this == SHARE || this == RELOAD;
        }

        int title(Tab tab) {
            return this == RELOAD && tab.isLoading() ? R.string.accessibility_btn_stop_loading : title;
        }

        int icon(Tab tab) {
            return this == RELOAD && tab.isLoading() ? R.drawable.material_ic_close_24dp : icon;
        }

        void run(ChromeTabbedActivity activity) {
            if (!activity.isInOverviewMode() && available(activity.getActivityTab())) {
                activity.onOptionsItemSelected(command, null);
            }
        }
    }

    private static final List<String> DEFAULTS = new ArrayList<>();
    static {
        for (Action action : Action.values()) DEFAULTS.add(action.name());
    }

    private final ChromeTabbedActivity mActivity;
    private final SharedPreferences mPrefs;
    private final BottomSheetDialog mSheet;
    private final int mAccent;
    private final int mSecondary;
    private QuickOrder mOrder;
    private TextView mPinSlot;

    static void attachHome(LinearLayout parent) {
        if (!(ContextUtils.activityFromContext(parent.getContext()) instanceof ChromeTabbedActivity activity)
                || !ToolbarPositionController.isToolbarPositionCustomizationEnabled(activity, false)) return;
        var home = new QuickActions(activity, null);
        int index = parent.indexOfChild(parent.findViewById(R.id.mv_tiles_container));
        if (index < 0) index = parent.indexOfChild(parent.findViewById(R.id.mv_tiles_layout_stub));
        parent.addView(home, index < 0 ? parent.getChildCount() - 1 : index, new LayoutParams(-1, -2));
        TabModelUtils.runOnTabStateInitialized(activity.getTabModelSelector(), selector -> {
            if (home.isAttachedToWindow()) home.refresh();
        });
    }

    static void show(ChromeTabbedActivity activity) {
        if (!activity.canShowAppMenu()) return;
        var tab = activity.getActivityTab();
        if (activity.isInOverviewMode() || tab == null || tab.isOffTheRecord()) {
            showFullMenu(activity);
            return;
        }
        var sheet = new BottomSheetDialog(activity);
        var scroll = new NestedScrollView(sheet.getContext());
        scroll.addView(new QuickActions(activity, sheet));
        sheet.setContentView(scroll);
        sheet.getBehavior().setSkipCollapsed(true);
        sheet.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        DestroyObserver destroy = sheet::dismiss;
        activity.getLifecycleDispatcher().register(destroy);
        sheet.setOnDismissListener(dialog -> activity.getLifecycleDispatcher().unregister(destroy));
        sheet.show();
    }

    private static void showFullMenu(ChromeTabbedActivity activity) {
        activity.getMenuOrKeyboardActionController().onMenuOrKeyboardAction(R.id.show_menu, false);
    }

    private static QuickOrder read(SharedPreferences prefs) {
        return QuickOrder.read(DEFAULTS, prefs.getString(QuickOrder.PREF, ""));
    }

    static void bindButton(ChromeTabbedActivity activity, ImageButton button, boolean space) {
        var prefs = PhoneBrowsing.prefs(activity);
        var tab = activity.getActivityTab();
        String key = space && prefs.contains(QuickOrder.PREF) ? read(prefs).pinned() : "";
        if (key.isEmpty() || !Action.valueOf(key).available(tab)) {
            button.setVisibility(GONE);
            return;
        }
        var action = Action.valueOf(key);
        button.setVisibility(VISIBLE);
        int icon = action.icon(tab);
        if (Integer.valueOf(icon).equals(button.getTag())) return;
        button.setTag(icon);
        button.setImageResource(icon);
        button.setContentDescription(activity.getString(action.title(tab)));
        button.setTooltipText(button.getContentDescription());
        button.setOnClickListener(v -> action.run(activity));
        button.setOnLongClickListener(v -> {
            show(activity);
            return true;
        });
    }

    private QuickActions(ChromeTabbedActivity activity, BottomSheetDialog sheet) {
        super(activity);
        mActivity = activity;
        mSheet = sheet;
        mPrefs = PhoneBrowsing.prefs(activity);
        mAccent = SemanticColorUtils.getColorPrimary(activity);
        mSecondary = SemanticColorUtils.getDefaultTextColorSecondary(activity);
        setOrientation(VERTICAL);
        if (sheet == null) setVisibility(GONE);
        setPadding(dp(16), dp(12), dp(16), dp(16));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mPrefs.registerOnSharedPreferenceChangeListener(this);
        if (mSheet != null) refresh();
        else post(this::refresh);
    }

    @Override
    protected void onDetachedFromWindow() {
        mPrefs.unregisterOnSharedPreferenceChangeListener(this);
        super.onDetachedFromWindow();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (QuickOrder.PREF.equals(key) || PhoneBrowsing.CLASSIC.equals(key)) post(this::refresh);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView label(CharSequence text, int size, int color) {
        var view = new TextView(mActivity);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(4), dp(6), dp(4), dp(6));
        TypedValue ripple = new TypedValue();
        if (mActivity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
                && ripple.resourceId != 0) {
            view.setForeground(mActivity.getDrawable(ripple.resourceId));
        }
        return view;
    }

    private void surface(View view, int color) {
        var shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(18));
        view.setBackground(shape);
    }

    private void refresh() {
        if (!isAttachedToWindow() || mActivity.isDestroyed()) return;
        removeAllViews();
        boolean classic = mPrefs.getBoolean(PhoneBrowsing.CLASSIC, false);
        setVisibility(GONE);
        if (classic) {
            if (mSheet != null) mSheet.dismiss();
            return;
        }
        var tab = mActivity.getActivityTab();
        if (tab == null || tab.isDestroyed() || tab.isOffTheRecord()) return;
        setVisibility(VISIBLE);
        mOrder = read(mPrefs);
        if (mSheet != null) addView(label(mActivity.getString(R.string.vium_drag_hint), 13, mSecondary));
        int count = 0;
        LinearLayout row = null;
        String previous = null;
        for (String key : mOrder.keys()) {
            var action = Action.valueOf(key);
            if (mSheet == null && action.pageOnly()) continue;
            if (!action.available(tab)) continue;
            if (count % 4 == 0) {
                row = new LinearLayout(mActivity);
                if (count == 0) surface(row, SemanticColorUtils.getColorSurfaceContainerHigh(mActivity));
                addView(row, new LayoutParams(-1, -2));
            }
            row.addView(tile(action, tab, previous), new LayoutParams(0, -1, 1));
            previous = key;
            if (++count == 4 && mSheet == null) break;
        }
        if (row != null && count % 4 != 0) row.setWeightSum(4);
        addPinSlot();
        if (mSheet == null) {
            addRecentTabs();
        } else {
            addFullMenu();
        }
    }

    private TextView tile(Action action, Tab tab, String previous) {
        String key = action.name();
        boolean pinned = key.equals(mOrder.pinned());
        int color = pinned ? mAccent : SemanticColorUtils.getDefaultTextColor(mActivity);
        var view = label(mActivity.getString(action.title(tab)), 12, color);
        view.setMinHeight(dp(76));
        view.setMaxLines(2);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setCompoundDrawablePadding(dp(5));
        var icon = mActivity.getDrawable(action.icon(tab)).mutate();
        icon.setTint(pinned ? mAccent : SemanticColorUtils.getDefaultIconColor(mActivity));
        icon.setBounds(0, 0, dp(24), dp(24));
        view.setCompoundDrawables(null, icon, null, null);
        view.setOnClickListener(v -> {
            if (mSheet != null) mSheet.dismiss();
            action.run(mActivity);
        });
        view.setOnLongClickListener(v -> {
            mPinSlot.setVisibility(VISIBLE);
            var data = new ClipData("", new String[]{"application/vnd.vium.action"}, new ClipData.Item(key));
            boolean started = v.startDragAndDrop(data, new DragShadowBuilder(v), action, 0);
            if (!started && mSheet == null) mPinSlot.setVisibility(GONE);
            return started;
        });
        view.setOnDragListener((v, event) -> drag(v, event, key));
        if (previous != null) {
            ViewCompat.addAccessibilityAction(view, mActivity.getString(R.string.vium_move_earlier),
                    (v, args) -> save(mOrder.move(key, previous)));
        }
        ViewCompat.addAccessibilityAction(view, mActivity.getString(
                pinned ? R.string.vium_unpin : R.string.vium_pin),
                (v, args) -> save(mOrder.pin(pinned ? "" : key)));
        return view;
    }

    private boolean drag(View view, DragEvent event, String target) {
        if (!(event.getLocalState() instanceof Action action)) return false;
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_ENTERED ->
                    surface(view, SemanticColorUtils.getColorPrimaryContainer(mActivity));
            case DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                if (target == null) surface(view, SemanticColorUtils.getColorSurfaceContainerHigh(mActivity));
                else view.setBackground(null);
                if (mSheet == null && event.getAction() == DragEvent.ACTION_DRAG_ENDED) {
                    mPinSlot.setVisibility(GONE);
                }
            }
            case DragEvent.ACTION_DROP -> {
                String key = action.name();
                return save(target == null ? mOrder.pin(key) : mOrder.move(key, target));
            }
        }
        return true;
    }

    private boolean save(QuickOrder order) {
        if (!order.equals(mOrder)) mPrefs.edit().putString(QuickOrder.PREF, order.save()).apply();
        return true;
    }

    private void addPinSlot() {
        String pin = mOrder.pinned();
        mPinSlot = label(mSheet == null || pin.isEmpty() ? mActivity.getString(R.string.vium_drop_toolbar)
                : mActivity.getString(R.string.vium_pinned, mActivity.getString(Action.valueOf(pin).title)),
                14, mAccent);
        surface(mPinSlot, SemanticColorUtils.getColorSurfaceContainerHigh(mActivity));
        mPinSlot.setMinHeight(dp(52));
        mPinSlot.setOnDragListener((v, event) -> drag(v, event, null));
        if (mSheet == null) mPinSlot.setVisibility(GONE);
        else if (!pin.isEmpty()) mPinSlot.setOnClickListener(v -> save(mOrder.pin("")));
        addView(mPinSlot, new LayoutParams(-1, -2));
    }

    private void addFullMenu() {
        var all = label(mActivity.getString(R.string.vium_full_menu), 15, mAccent);
        all.setMinHeight(dp(52));
        all.setOnClickListener(v -> {
            mSheet.dismiss();
            mActivity.getWindow().getDecorView().post(() -> showFullMenu(mActivity));
        });
        addView(all, new LayoutParams(-1, -2));
    }

    private void addRecentTabs() {
        var model = mActivity.getCurrentTabModel();
        if (model.isIncognito()) return;
        Tab first = null;
        Tab second = null;
        for (int i = 0; i < model.getCount(); i++) {
            var tab = model.getTabAt(i);
            if (tab == null || tab == mActivity.getActivityTab() || tab.isClosing() || tab.isDestroyed()
                    || tab.isOffTheRecord() || tab.getTabHasSensitiveContent()
                    || !UrlUtilities.isHttpOrHttps(tab.getUrl())) continue;
            if (first == null || first.getTimestampMillis() < tab.getTimestampMillis()) {
                second = first;
                first = tab;
            } else if (second == null || second.getTimestampMillis() < tab.getTimestampMillis()) {
                second = tab;
            }
        }
        if (first == null) return;
        var header = label(mActivity.getString(R.string.vium_continue), 14, mSecondary);
        header.setGravity(Gravity.START);
        header.setTypeface(null, Typeface.BOLD);
        addView(header);
        addRecentTab(first);
        if (second != null) addRecentTab(second);
    }

    private void addRecentTab(Tab tab) {
        String host = tab.getUrl().getHost();
        var item = label(tab.getTitle().isBlank() ? host : host + "  ·  " + tab.getTitle(),
                15, SemanticColorUtils.getDefaultTextColor(mActivity));
        item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        item.setSingleLine();
        item.setEllipsize(TextUtils.TruncateAt.END);
        item.setMinHeight(dp(48));
        item.setOnClickListener(v -> {
            var model = mActivity.getCurrentTabModel();
            int index = model.indexOf(tab);
            if (!model.isIncognito() && index >= 0 && !tab.isClosing() && !tab.isDestroyed()
                    && !tab.getTabHasSensitiveContent()) TabModelUtils.setIndex(model, index);
        });
        addView(item, new LayoutParams(-1, -2));
    }
}

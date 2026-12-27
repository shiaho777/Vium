package org.chromium.chrome.browser.local;

import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.TypedValue;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.chromium.base.ContextUtils;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.history.LocalProfileHistory;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.url.GURL;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

final class LocalFeed extends LinearLayout implements SharedPreferences.OnSharedPreferenceChangeListener {
    private final Profile mProfile;
    private final String mKey;
    private final Consumer<String> mOpen;
    private Runnable mStop;
    private int mGeneration;

    LocalFeed(LinearLayout parent, Profile profile, Consumer<String> open) {
        super(parent.getContext());
        mProfile = profile;
        mKey = key(profile);
        mOpen = open;
        setOrientation(VERTICAL);
        setPadding(dp(18), dp(12), dp(18), dp(24));
        setVisibility(GONE);
        parent.addView(this, parent.getChildCount() - 1, new LayoutParams(-1, -2));
    }

    static String key(Profile profile) {
        return "vium.feed." + ProfileManager.requireLocalOriginalProfileDirectory(profile).getAbsolutePath();
    }

    static SharedPreferences prefs() {
        return ContextUtils.getAppSharedPreferences();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        prefs().registerOnSharedPreferenceChangeListener(this);
        refresh();
    }

    @Override
    protected void onDetachedFromWindow() {
        prefs().unregisterOnSharedPreferenceChangeListener(this);
        mGeneration++;
        if (mStop != null) mStop.run();
        mStop = null;
        super.onDetachedFromWindow();
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus && isAttachedToWindow()) refresh();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences preferences, String changed) {
        if (mKey.equals(changed) || (mKey + ".hidden").equals(changed)) refresh();
    }

    private void refresh() {
        int generation = ++mGeneration;
        if (!prefs().getBoolean(mKey, false) || !LocalProfileHistory.isInstalled()) {
            setVisibility(GONE);
            removeAllViews();
            if (mStop != null) mStop.run();
            mStop = null;
            return;
        }
        if (mStop == null) {
            mStop = LocalProfileHistory.get().observeDeletions(
                    ProfileManager.requireLocalOriginalProfileDirectory(mProfile),
                    (urls, range, all) -> {
                        mGeneration++;
                        removeAllViews();
                        setVisibility(GONE);
                        post(() -> {
                            if (isAttachedToWindow()) refresh();
                        });
                    });
        }
        new BrowserData(mProfile, true, data -> {
            if (generation == mGeneration && data != null) display(data.snapshot);
        }).read(true, true);
    }

    private static String digest(String host) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(host.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record Page(Vault.Item item, String host, double score) {}

    private void display(Vault data) {
        removeAllViews();
        Set<String> hidden = prefs().getStringSet(mKey + ".hidden", Set.of());
        Map<String, Double> interest = new HashMap<>();
        ArrayList<Page> pages = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (var item : data.items.values()) {
            if (item.url().isEmpty()) continue;
            GURL url = new GURL(item.url());
            String host = url.getHost();
            if (hidden.contains(digest(host))) continue;
            long age = now - (item.time() / 1000 - 11644473600000L);
            double score = item.visit() ? 1.0 / (1 + Math.max(0, age) / 604800000.0) : 1.25;
            interest.merge(host, score, Double::sum);
            pages.add(new Page(item, host, score));
        }
        pages.sort(Comparator.comparingDouble(
                (Page p) -> p.score() + Math.log1p(interest.get(p.host()))).reversed());
        setVisibility(pages.isEmpty() && hidden.isEmpty() ? GONE : VISIBLE);
        addView(label(getContext().getString(R.string.vium_feed), 18));
        Set<String> shown = new HashSet<>();
        for (Page page : pages) {
            if (!shown.add(page.host())) continue;
            LinearLayout row = new LinearLayout(getContext());
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            LinearLayout content = new LinearLayout(getContext());
            content.setOrientation(VERTICAL);
            content.setPadding(0, dp(12), 0, dp(12));
            String title = page.item().title();
            content.addView(label(title.isEmpty() ? page.host() : title, 16));
            TextView source = label(page.host() + " · " + getContext().getString(
                    page.item().visit() ? R.string.vium_recent : R.string.vium_saved_page), 13);
            source.setAlpha(0.72f);
            content.addView(source);
            TypedValue selectable = new TypedValue();
            getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackground, selectable, true);
            content.setBackgroundResource(selectable.resourceId);
            content.setOnClickListener(view -> mOpen.accept(page.item().url()));
            row.addView(content, new LayoutParams(0, -2, 1f));
            ImageButton hide = new ImageButton(getContext());
            hide.setImageResource(android.R.drawable.ic_menu_close_clear_cancel);
            hide.setColorFilter(source.getCurrentTextColor());
            hide.setBackgroundResource(selectable.resourceId);
            hide.setContentDescription(getContext().getString(R.string.vium_hide) + " " + page.host());
            hide.setOnClickListener(view -> {
                Set<String> next = new HashSet<>(hidden);
                next.add(digest(page.host()));
                prefs().edit().putStringSet(mKey + ".hidden", next).apply();
            });
            row.addView(hide, new LayoutParams(dp(48), dp(48)));
            addView(row);
            if (shown.size() == 5) break;
        }
        if (!hidden.isEmpty()) {
            TextView reset = label(getContext().getString(R.string.vium_reset), 14);
            reset.setPadding(0, dp(14), 0, dp(14));
            reset.setOnClickListener(view -> prefs().edit().remove(mKey + ".hidden").apply());
            addView(reset);
        }
    }

    private TextView label(String text, int sp) {
        TextView view = new TextView(getContext());
        view.setTextAppearance(android.R.style.TextAppearance_Material_Body1);
        view.setTextSize(sp);
        view.setText(text);
        view.setMaxLines(1);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }
}

package org.chromium.chrome.browser.settings;

import android.app.Activity;
import android.app.Dialog;
import android.widget.LinearLayout;

import androidx.preference.PreferenceFragmentCompat;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.ui.modelutil.MVCListAdapter.ModelList;
import org.chromium.url.GURL;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

@NullMarked
public interface LocalBrowserFeatures {
    static @Nullable LocalBrowserFeatures get() {
        return ServiceLoaderUtil.maybeCreate(LocalBrowserFeatures.class);
    }

    default void onBrowserResume(Activity activity, Profile profile) {}
    default @Nullable Dialog createLinkMenu(Activity activity, Tab tab, GURL target,
            List<ModelList> items, IntConsumer select) {
        return null;
    }
    void addSettings(PreferenceFragmentCompat fragment, Profile profile);
    void attachFeed(LinearLayout parent, Profile profile, Consumer<String> open);
}

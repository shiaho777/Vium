package org.chromium.chrome.browser.settings;

import android.widget.LinearLayout;

import androidx.preference.PreferenceFragmentCompat;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;

import java.util.function.Consumer;

@NullMarked
public interface LocalBrowserFeatures {
    static @Nullable LocalBrowserFeatures get() {
        return ServiceLoaderUtil.maybeCreate(LocalBrowserFeatures.class);
    }

    default void onBrowserResume(android.app.Activity activity, Profile profile) {}
    void addSettings(PreferenceFragmentCompat fragment, Profile profile);
    void attachFeed(LinearLayout parent, Profile profile, Consumer<String> open);
}

package org.chromium.chrome.browser.omnibox;

import org.chromium.base.ContextUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.app.tabwindow.TabWindowManagerSingleton;
import org.chromium.chrome.browser.init.WarmupNetwork;
import org.chromium.chrome.browser.local.PhoneBrowsing;
import org.chromium.chrome.browser.omnibox.suggestions.AutocompleteController;
import org.chromium.chrome.browser.omnibox.suggestions.LocalAutocompleteController;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileKeyedMap;
import org.chromium.chrome.browser.tab.Tab;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@NullMarked
@ServiceImpl(AutocompleteController.LocalFactory.class)
public final class ViumAutocompleteFactory implements AutocompleteController.LocalFactory {
    private final ProfileKeyedMap<LocalAutocompleteController> mControllers =
            ProfileKeyedMap.createMapOfDestroyables();

    @Override
    public @Nullable AutocompleteController getForProfile(Profile profile) {
        if (!profile.isLocalProfile() || profile.shutdownStarted()) return null;
        return mControllers.getForProfile(
                profile,
                key ->
                        new LocalAutocompleteController(
                                key,
                                () -> getOpenTabs(key),
                                () -> {
                                    var context = ContextUtils.getApplicationContext();
                                    return PhoneBrowsing.enabled(context)
                                            ? context.getString(R.string.vium_switch_tab) : null;
                                },
                                url -> WarmupNetwork.prefetch(key, url.getSpec())));
    }

    private static List<Tab> getOpenTabs(Profile profile) {
        var manager = TabWindowManagerSingleton.getInstanceIfCreated();
        if (manager == null) return List.of();

        var tabs = new ArrayList<Tab>();
        for (var selector : manager.getAllTabModelSelectors()) {
            var model = selector.getModel(profile.isOffTheRecord());
            if (model.getProfile() != profile) continue;
            for (int i = 0; i < model.getCount(); i++) {
                var tab = model.getTabAt(i);
                if (tab != null && !tab.isClosing() && !tab.isDestroyed()) {
                    tabs.add(tab);
                }
            }
        }
        tabs.sort(Comparator.comparingLong(Tab::getTimestampMillis).reversed());
        return tabs;
    }
}

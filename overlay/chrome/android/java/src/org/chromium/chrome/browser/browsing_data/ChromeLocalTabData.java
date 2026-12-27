package org.chromium.chrome.browser.browsing_data;

import org.chromium.base.metrics.RecordUserAction;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.app.tabwindow.TabWindowManagerSingleton;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.tabmodel.ArchivedTabModelSelectorHolder;
import org.chromium.chrome.browser.tabmodel.TabModelJniBridge;

import java.util.ArrayList;
import java.util.List;

@NullMarked
public final class ChromeLocalTabData {
    record Counts(int tabs, int windows) {}

    private ChromeLocalTabData() {}

    public static void closeTabs(Profile profile, long beginMillis, long endMillis) {
        RecordUserAction.record("ClearBrowsingData_Tabs");
        for (var model : getWindowModels(profile)) {
            model.closeTabsNavigatedInTimeWindow(beginMillis, endMillis);
        }
        var archived = getArchivedModel(profile);
        if (archived != null) {
            archived.closeTabsNavigatedInTimeWindow(beginMillis, endMillis);
        }
    }

    static Counts countTabs(Profile profile, long beginMillis, long endMillis) {
        int tabs = 0;
        int windows = 0;
        for (var model : getWindowModels(profile)) {
            int count = model.getTabCountNavigatedInTimeWindow(beginMillis, endMillis);
            if (count > 0) {
                tabs += count;
                windows++;
            }
        }
        var archived = getArchivedModel(profile);
        if (archived != null) {
            tabs += archived.getTabCountNavigatedInTimeWindow(beginMillis, endMillis);
        }
        return new Counts(tabs, windows);
    }

    private static List<TabModelJniBridge> getWindowModels(Profile profile) {
        if (profile.isOffTheRecord()) return List.of();
        var manager = TabWindowManagerSingleton.getInstanceIfCreated();
        if (manager == null) return List.of();
        var models = new ArrayList<TabModelJniBridge>();
        for (var selector : manager.getAllTabModelSelectors()) {
            if (selector.getModel(false) instanceof TabModelJniBridge model
                    && model.getProfile() == profile) {
                models.add(model);
            }
        }
        return models;
    }

    private static @Nullable TabModelJniBridge getArchivedModel(Profile profile) {
        var selector = ArchivedTabModelSelectorHolder.getInstance(profile);
        return selector != null
                        && selector.getModel(false) instanceof TabModelJniBridge model
                        && model.getProfile() == profile
                ? model
                : null;
    }
}

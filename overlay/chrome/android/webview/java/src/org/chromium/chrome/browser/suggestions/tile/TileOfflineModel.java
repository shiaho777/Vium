package org.chromium.chrome.browser.suggestions.tile;

import android.content.Context;
import android.net.Uri;

import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.download.items.PageArchiveStore;
import org.chromium.chrome.browser.profiles.Profile;

import java.util.Map;

@NullMarked
final class TileOfflineModel implements TileGroup.OfflineAvailabilityObserver {
    private final Context mContext;
    private final TileGroup mGroup;
    private final @Nullable String mProfileName;
    private final @Nullable Runnable mStopObserving;
    private boolean mDestroyed;
    private boolean mQueryPending;
    private boolean mRefreshRequested;

    TileOfflineModel(Context context, Profile profile, TileGroup group) {
        mGroup = group;
        mContext = context.getApplicationContext();
        mProfileName = profile.isOffTheRecord() ? null : profile.getBaseName();
        mStopObserving =
                mProfileName == null
                        ? null
                        : PageArchiveStore.observeChanges(
                                mContext, this::updateAllSuggestionsOfflineAvailability);
    }

    @Override
    public void updateAllSuggestionsOfflineAvailability() {
        String profileName = mProfileName;
        if (mDestroyed || profileName == null) return;
        if (mQueryPending) {
            mRefreshRequested = true;
            return;
        }
        mQueryPending = true;
        PostTask.postTask(
                TaskTraits.USER_VISIBLE_MAY_BLOCK,
                () -> {
                    var archives =
                            PageArchiveStore.readAvailableProfileArchives(mContext, profileName);
                    PostTask.postTask(TaskTraits.UI_DEFAULT, () -> onArchivesRead(archives));
                });
    }

    private void onArchivesRead(@Nullable Map<String, Uri> archives) {
        mQueryPending = false;
        if (mDestroyed) return;
        if (mRefreshRequested) {
            mRefreshRequested = false;
            updateAllSuggestionsOfflineAvailability();
            return;
        }
        if (archives == null) return;
        for (Tile tile : mGroup.getOfflineTiles()) {
            boolean wasAvailable = tile.isOfflineAvailable();
            tile.setOfflineArchiveUri(
                    archives.get(PageArchiveStore.withoutFragment(tile.getUrl().getSpec())));
            if (wasAvailable != tile.isOfflineAvailable()) {
                mGroup.onOfflineBadgeVisibilityChanged(tile);
            }
        }
    }

    @Override
    public void onDestroy() {
        mDestroyed = true;
        if (mStopObserving != null) mStopObserving.run();
    }
}

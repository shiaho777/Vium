package org.chromium.chrome.browser.suggestions.tile;

import static org.chromium.build.NullUtil.assumeNonNull;

import android.content.Context;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.offlinepages.OfflinePageBridge;
import org.chromium.chrome.browser.offlinepages.OfflinePageItem;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.suggestions.SuggestionsOfflineModelObserver;

@NullMarked
final class TileOfflineModel extends SuggestionsOfflineModelObserver<Tile>
        implements TileGroup.OfflineAvailabilityObserver {
    private final TileGroup mGroup;

    TileOfflineModel(Context context, Profile profile, TileGroup group) {
        this(assumeNonNull(OfflinePageBridge.getForProfile(profile)), group);
    }

    TileOfflineModel(OfflinePageBridge bridge, TileGroup group) {
        super(bridge);
        mGroup = group;
    }

    @Override
    public void onSuggestionOfflineIdChanged(Tile tile, @Nullable OfflinePageItem item) {
        boolean wasAvailable = tile.isOfflineAvailable();
        tile.setOfflinePageOfflineId(item == null ? null : item.getOfflineId());
        if (wasAvailable != tile.isOfflineAvailable()) mGroup.onOfflineBadgeVisibilityChanged(tile);
    }

    @Override
    public Iterable<Tile> getOfflinableSuggestions() {
        return mGroup.getOfflineTiles();
    }
}

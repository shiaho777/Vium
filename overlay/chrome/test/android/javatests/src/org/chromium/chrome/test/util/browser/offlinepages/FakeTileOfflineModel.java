package org.chromium.chrome.test.util.browser.offlinepages;

import org.chromium.chrome.browser.suggestions.tile.TileGroup;
import org.chromium.url.GURL;

import java.util.Map;

public final class FakeTileOfflineModel implements TileGroup.OfflineAvailabilityObserver {
    private final TileGroup mGroup;
    private final Map<GURL, Long> mOfflineIds;

    public FakeTileOfflineModel(TileGroup group, Map<GURL, Long> offlineIds) {
        mGroup = group;
        mOfflineIds = offlineIds;
    }

    @Override
    public void updateAllSuggestionsOfflineAvailability() {
        for (var tile : mGroup.getOfflineTiles()) {
            boolean wasAvailable = tile.isOfflineAvailable();
            tile.setOfflinePageOfflineId(mOfflineIds.get(tile.getUrl()));
            if (wasAvailable != tile.isOfflineAvailable()) {
                mGroup.onOfflineBadgeVisibilityChanged(tile);
            }
        }
    }

    @Override
    public void onDestroy() {}
}

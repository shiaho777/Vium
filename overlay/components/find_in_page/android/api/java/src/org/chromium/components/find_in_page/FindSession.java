package org.chromium.components.find_in_page;

import org.chromium.build.annotations.NullMarked;

@NullMarked
public interface FindSession {
    void startFinding(String searchText, boolean forward);

    void stopFinding(boolean clearSelection);

    String getPreviousFindText();

    void destroy();

    default boolean supportsMatchRects() {
        return false;
    }

    default void requestFindMatchRects(int currentVersion) {}

    default void activateNearestFindResult(float x, float y) {}

    default void activateFindInPageResultForAccessibility() {}
}

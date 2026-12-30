package org.chromium.chrome.browser.engine;

import android.content.Context;
import android.view.View;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.function.Consumer;

@NullMarked
@FunctionalInterface
public interface PageSessionFactory {
    default PageSessionFactory forUrl(@Nullable String url) {
        return this;
    }

    default boolean routesStartPage() {
        return false;
    }

    default @Nullable PageSessionFactory redirectFromStartPage(PageSession current, String url) {
        return null;
    }

    default PageSessionFactory forState(@Nullable SavedPageState state) {
        return state == null ? this : forUrl(state.getVirtualUrlFromState());
    }

    PageSession create(
            Context context, Consumer<@Nullable View> surfaceChanged, PageLoadObserver observer);
}

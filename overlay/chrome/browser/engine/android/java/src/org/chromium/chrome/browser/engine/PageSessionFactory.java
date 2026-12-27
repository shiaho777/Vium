package org.chromium.chrome.browser.engine;

import android.content.Context;
import android.view.View;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.function.Consumer;

@NullMarked
@FunctionalInterface
public interface PageSessionFactory {
    PageSession create(
            Context context, Consumer<@Nullable View> surfaceChanged, PageLoadObserver observer);
}

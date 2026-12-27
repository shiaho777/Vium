package org.chromium.chrome.browser.engine;

import android.graphics.RectF;

import org.chromium.build.annotations.NullMarked;

import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

@NullMarked
public interface PageAutofillDelegate {
    record FillRequest(String pageUrl, String field, Set<String> fields, RectF bounds,
            Consumer<Map<String, String>> fill, BooleanSupplier isCurrent) {}

    void onFillRequested(FillRequest request);

    void onFillDismissed();

    default void onAddressSubmitted(Map<String, String> fields) {}
}

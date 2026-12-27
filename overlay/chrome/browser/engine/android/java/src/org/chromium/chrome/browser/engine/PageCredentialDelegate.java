package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

@NullMarked
public interface PageCredentialDelegate {
    record Login(String username, String password) {}

    record Submission(String sourceUrl, String actionUrl, Login credential,
            BooleanSupplier isCurrent) {}

    record FillRequest(String pageUrl, Consumer<Login> fill,
            BooleanSupplier isCurrent) {}

    boolean isEnabled();

    void onSubmission(Submission submission);

    void onFillRequested(FillRequest request);
}

package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;

import java.util.concurrent.CompletionStage;

@NullMarked
public record PageWindowRequest(
        boolean dialog,
        PageSessionFactory sessionFactory,
        CompletionStage<Boolean> handoffResult) {}

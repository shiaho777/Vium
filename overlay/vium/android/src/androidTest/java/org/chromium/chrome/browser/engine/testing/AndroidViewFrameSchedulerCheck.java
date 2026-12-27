package org.chromium.chrome.browser.engine.testing;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Color;
import android.view.View;
import android.widget.FrameLayout;

import org.chromium.chrome.browser.engine.AndroidViewFrameScheduler;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public final class AndroidViewFrameSchedulerCheck {
    public static final class SoftwareActivity extends Activity {}

    private final Instrumentation mInstrumentation;

    AndroidViewFrameSchedulerCheck(Instrumentation instrumentation) {
        mInstrumentation = instrumentation;
    }

    void run() throws Exception {
        checkFrames(FileChooserTestActivity.class, true);
        checkFrames(SoftwareActivity.class, false);
    }

    private void checkFrames(Class<? extends Activity> activityClass, boolean hardware)
            throws Exception {
        Activity activity =
                mInstrumentation.startActivitySync(
                        new Intent(mInstrumentation.getTargetContext(), activityClass)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var events = new LinkedBlockingQueue<String>();
        var fixture = onMain(() -> new FrameFixture(activity, events));
        try {
            onMain(
                    () -> {
                        fixture.scheduler.requestFrame();
                        require(!fixture.scheduler.canDraw(), "Detached view can draw");
                    });
            require(events.poll(250, TimeUnit.MILLISECONDS) == null, "Detached frame was reported");

            onMain(
                    () -> {
                        fixture.root.addView(fixture.page);
                        fixture.scheduler.requestFrame();
                        fixture.scheduler.requestFrame();
                    });
            awaitFrame(events);
            awaitFrame(events);
            require(
                    onMain(fixture.page::isHardwareAccelerated) == hardware,
                    "Fixture used the wrong Android drawing mode");
            require(events.poll(250, TimeUnit.MILLISECONDS) == null, "Requests were not coalesced");

            onMain(
                    () -> {
                        fixture.page.setVisibility(View.INVISIBLE);
                        fixture.scheduler.onVisibilityChanged();
                        fixture.scheduler.requestFrame();
                    });
            require(events.poll(250, TimeUnit.MILLISECONDS) == null, "Invisible frame was reported");
            onMain(
                    () -> {
                        fixture.page.setVisibility(View.VISIBLE);
                        fixture.scheduler.onVisibilityChanged();
                    });
            awaitFrame(events);

            onMain(
                    () -> {
                        fixture.detachDuringLayout = true;
                        fixture.scheduler.requestFrame();
                    });
            require("layout".equals(events.poll(5, TimeUnit.SECONDS)), "Detach test missed layout");
            require(events.poll(250, TimeUnit.MILLISECONDS) == null, "Canceled frame was reported");
            onMain(() -> fixture.root.addView(fixture.page));
            awaitFrame(events);

            onMain(
                    () -> {
                        fixture.scheduler.requestFrame();
                        fixture.scheduler.destroy();
                        fixture.scheduler.requestFrame();
                    });
            require(events.poll(250, TimeUnit.MILLISECONDS) == null, "Destroyed scheduler ran");
        } finally {
            onMain(
                    () -> {
                        fixture.scheduler.destroy();
                        activity.finish();
                    });
        }
    }

    private static void awaitFrame(LinkedBlockingQueue<String> events) throws Exception {
        require("layout".equals(events.poll(5, TimeUnit.SECONDS)), "Android layout was not dispatched");
        require("frame".equals(events.poll(5, TimeUnit.SECONDS)), "Android draw was not acknowledged");
    }

    private <T> T onMain(Supplier<T> action) throws Exception {
        var result = new CompletableFuture<T>();
        mInstrumentation.runOnMainSync(
                () -> {
                    try {
                        result.complete(action.get());
                    } catch (RuntimeException | AssertionError failure) {
                        result.completeExceptionally(failure);
                    }
                });
        return result.get(5, TimeUnit.SECONDS);
    }

    private void onMain(Runnable action) throws Exception {
        onMain(
                () -> {
                    action.run();
                    return null;
                });
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static final class FrameFixture {
        final FrameLayout root;
        final View page;
        final AndroidViewFrameScheduler scheduler;
        boolean requestSecondFrame = true;
        boolean detachDuringLayout;

        FrameFixture(Activity activity, LinkedBlockingQueue<String> events) {
            root = new FrameLayout(activity);
            activity.setContentView(root);
            page = new View(activity);
            page.setBackgroundColor(Color.RED);
            scheduler =
                    new AndroidViewFrameScheduler(
                            page, () -> onLayout(events), () -> events.add("frame"));
        }

        private void onLayout(LinkedBlockingQueue<String> events) {
            events.add("layout");
            if (requestSecondFrame) {
                requestSecondFrame = false;
                scheduler.requestFrame();
            }
            if (detachDuringLayout) {
                detachDuringLayout = false;
                root.removeView(page);
            }
        }
    }
}

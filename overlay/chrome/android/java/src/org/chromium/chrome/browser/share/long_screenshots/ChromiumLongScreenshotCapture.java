package org.chromium.chrome.browser.share.long_screenshots;

import android.app.Activity;
import android.graphics.Point;
import android.util.Size;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.paint_preview.PaintPreviewCompositorUtils;
import org.chromium.chrome.browser.share.long_screenshots.LongScreenshotsUtils.BitmapGeneratorStatus;
import org.chromium.chrome.browser.share.long_screenshots.bitmap_generation.EntryManager;
import org.chromium.chrome.browser.share.long_screenshots.bitmap_generation.LongScreenshotsEntry.EntryStatus;
import org.chromium.chrome.browser.tab.Tab;

@NullMarked
public final class ChromiumLongScreenshotCapture implements LongScreenshotCapture {
    @ServiceImpl(LongScreenshotCapture.Factory.class)
    public static final class FactoryImpl implements LongScreenshotCapture.Factory {
        @Override
        public LongScreenshotCapture create(Activity activity, Tab tab) {
            var entries = new EntryManager(activity, tab, false);
            PaintPreviewCompositorUtils.warmupCompositor();
            return new ChromiumLongScreenshotCapture(entries);
        }
    }

    private final EntryManager mEntries;

    ChromiumLongScreenshotCapture(EntryManager entries) {
        mEntries = entries;
    }

    @Override
    public void capture(Completion completion) {
        mEntries.addBitmapGeneratorObserver(
                new EntryManager.BitmapGeneratorObserver() {
                    @Override
                    public void onStatusChange(int status) {
                        if (status == EntryStatus.CAPTURE_IN_PROGRESS
                                || status == EntryStatus.CAPTURE_COMPLETE) {
                            return;
                        }
                        mEntries.removeBitmapGeneratorObserver(this);
                        completion.onCapture(
                                null,
                                status == EntryStatus.INSUFFICIENT_MEMORY
                                        ? BitmapGeneratorStatus.INSUFFICIENT_MEMORY
                                        : BitmapGeneratorStatus.GENERATION_ERROR);
                    }

                    @Override
                    public void onCompositorReady(Size size, Point offset) {
                        mEntries.removeBitmapGeneratorObserver(this);
                        var entry = mEntries.generateFullpageEntry();
                        entry.setListener(
                                status -> {
                                    if (status == EntryStatus.BITMAP_GENERATION_IN_PROGRESS) return;
                                    completion.onCapture(
                                            status == EntryStatus.BITMAP_GENERATED
                                                    ? entry.getBitmap()
                                                    : null,
                                            BitmapGeneratorStatus.CAPTURE_COMPLETE);
                                });
                    }
                });
    }
}

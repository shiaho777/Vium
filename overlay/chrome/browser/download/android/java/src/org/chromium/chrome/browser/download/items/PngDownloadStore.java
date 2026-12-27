package org.chromium.chrome.browser.download.items;

import android.content.Context;
import android.graphics.Bitmap;

import org.chromium.base.Log;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public final class PngDownloadStore {
    static final String MIME_TYPE = "image/png";
    private static final String TAG = "PngDownloadStore";

    private PngDownloadStore() {}

    public static void save(Context context, String fileName, Bitmap bitmap) {
        @Nullable Bitmap snapshot;
        try {
            snapshot = bitmap.copy(Bitmap.Config.ARGB_8888, false);
        } catch (RuntimeException | OutOfMemoryError failure) {
            Log.w(TAG, "Could not copy image for download", failure);
            return;
        }
        if (snapshot == null) return;

        var application = context.getApplicationContext();
        var safeName = PublishedDownloadStore.fileName(fileName, "image", ".png");
        PostTask.postTask(
                TaskTraits.USER_VISIBLE_MAY_BLOCK,
                () -> {
                    try {
                        PublishedDownloadStore.publish(
                                application,
                                safeName,
                                MIME_TYPE,
                                output -> snapshot.compress(Bitmap.CompressFormat.PNG, 100, output));
                    } finally {
                        snapshot.recycle();
                    }
                });
    }
}

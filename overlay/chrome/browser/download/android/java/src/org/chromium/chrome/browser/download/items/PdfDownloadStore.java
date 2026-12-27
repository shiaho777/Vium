package org.chromium.chrome.browser.download.items;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;

import org.chromium.base.Log;
import org.chromium.base.ThreadUtils;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.ui.base.MimeTypeUtils;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.Consumer;

@NullMarked
public final class PdfDownloadStore {
    private static final String TAG = "PdfDownloadStore";
    private static final int HEADER_LIMIT = 1024;

    private PdfDownloadStore() {}

    public static void save(
            Context context, Uri source, @Nullable String title, Consumer<Boolean> onComplete) {
        ThreadUtils.checkUiThread();
        var application = context.getApplicationContext();
        PostTask.postTask(
                TaskTraits.USER_VISIBLE_MAY_BLOCK,
                () -> {
                    boolean saved = publish(application, source, title);
                    PostTask.postTask(TaskTraits.UI_DEFAULT, () -> onComplete.accept(saved));
                });
    }

    private static boolean publish(Context context, Uri source, @Nullable String title) {
        try (var sourceStream = openSource(context, source)) {
            if (sourceStream == null) return false;
            var input = new BufferedInputStream(sourceStream);
            if (!startsWithPdfHeader(input)) return false;
            return PublishedDownloadStore.publish(
                    context,
                    input,
                    PublishedDownloadStore.fileName(title, "document", ".pdf"),
                    MimeTypeUtils.PDF_MIME_TYPE,
                    null);
        } catch (IOException | RuntimeException failure) {
            Log.w(TAG, "Could not export PDF", failure);
            return false;
        }
    }

    private static @Nullable InputStream openSource(Context context, Uri source) throws IOException {
        String authority = source.getAuthority();
        if (ContentResolver.SCHEME_CONTENT.equals(source.getScheme()) && authority != null) {
            return context.getContentResolver().openInputStream(source);
        }
        String path = source.getPath();
        if (!ContentResolver.SCHEME_FILE.equals(source.getScheme())
                || (authority != null && !authority.isEmpty())
                || path == null) {
            return null;
        }
        var file = new File(path).getCanonicalFile();
        if (!isWithin(file, context.getCacheDir())
                && !isWithin(file, context.getExternalCacheDir())
                && !isWithin(file, context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS))
                && !isWithin(
                        file,
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))) {
            return null;
        }
        return new FileInputStream(file);
    }

    private static boolean isWithin(File file, @Nullable File directory) throws IOException {
        return directory != null
                && file.getPath().startsWith(directory.getCanonicalPath() + File.separator);
    }

    private static boolean startsWithPdfHeader(BufferedInputStream input) throws IOException {
        String marker = "%PDF-";
        input.mark(HEADER_LIMIT);
        int matched = 0;
        for (int i = 0; i < HEADER_LIMIT; i++) {
            int value = input.read();
            if (value == -1) break;
            matched = value == marker.charAt(matched) ? matched + 1 : (value == '%' ? 1 : 0);
            if (matched == marker.length()) {
                input.reset();
                return true;
            }
        }
        return false;
    }
}

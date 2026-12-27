package org.chromium.chrome.browser.download.items;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.FileUtils;
import android.provider.MediaStore;
import android.provider.MediaStore.DownloadColumns;
import android.provider.MediaStore.MediaColumns;

import org.chromium.base.Log;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.components.offline_items_collection.RenameResult;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Pattern;

@NullMarked
final class PublishedDownloadStore {
    static final Uri COLLECTION = MediaStore.Downloads.EXTERNAL_CONTENT_URI;

    private static final String RELATIVE_PATH = Environment.DIRECTORY_DOWNLOADS + "/Vium";
    private static final String TAG = "PublishedDownloads";
    private static final int MAX_NAME_LENGTH = 100;
    private static final Pattern INVALID_NAME_CHARACTERS =
            Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");

    private PublishedDownloadStore() {}

    @FunctionalInterface
    interface ContentWriter {
        boolean write(OutputStream output) throws IOException;
    }

    static String fileName(@Nullable String suggested, String fallback, String extension) {
        String name =
                suggested == null ? "" : INVALID_NAME_CHARACTERS.matcher(suggested).replaceAll("_").trim();
        if (name.toLowerCase(Locale.ROOT).endsWith(extension)) {
            name = name.substring(0, name.length() - extension.length());
        }
        if (name.isEmpty() || name.startsWith(".")) name = fallback;
        if (name.codePointCount(0, name.length()) > MAX_NAME_LENGTH) {
            name = name.substring(0, name.offsetByCodePoints(0, MAX_NAME_LENGTH));
        }
        return name + extension;
    }

    static @Nullable Cursor query(Context context, Uri uri, String[] columns, String mimeType) {
        return query(context, uri, columns, mimeType, false);
    }

    static @Nullable Cursor query(
            Context context, Uri uri, String[] columns, String mimeType, boolean includePending) {
        return context.getContentResolver()
                .query(
                        uri, columns, selection(mimeType, includePending),
                        selectionArgs(context, mimeType), null);
    }

    static @RenameResult int rename(
            Context context, Uri uri, String mimeType, String currentName, String name) {
        if (name.getBytes(StandardCharsets.UTF_8).length > 255) {
            return RenameResult.FAILURE_NAME_TOO_LONG;
        }
        int extensionStart = currentName.lastIndexOf('.');
        String extension =
                PageArchiveStore.MIME_TYPE.equals(mimeType)
                        ? PageArchiveStore.archiveExtension(currentName)
                        : extensionStart <= 0 ? null : currentName.substring(extensionStart);
        if (extension == null
                || name.isEmpty()
                || !name.equals(name.trim())
                || name.startsWith(".")
                || INVALID_NAME_CHARACTERS.matcher(name).find()
                || (!name.equals(currentName) && !name.endsWith(extension))) {
            return RenameResult.FAILURE_NAME_INVALID;
        }

        var resolver = context.getContentResolver();
        try {
            String selection = selection(mimeType, false) + " AND " + MediaColumns.DISPLAY_NAME + " = ?";
            try (var source =
                    resolver.query(
                            uri,
                            new String[] {MediaColumns._ID},
                            selection,
                            selectionArgs(context, mimeType, currentName),
                            null)) {
                if (source == null || !source.moveToFirst()) {
                    return RenameResult.FAILURE_UNAVAILABLE;
                }
            }
            if (currentName.equals(name)) return RenameResult.SUCCESS;
            try (var conflict = resolver.query(
                    COLLECTION,
                    new String[] {MediaColumns._ID},
                    MediaColumns.RELATIVE_PATH + " = ? AND " + MediaColumns.DISPLAY_NAME + " = ?",
                    new String[] {RELATIVE_PATH + "/", name},
                    null)) {
                if (conflict == null) return RenameResult.FAILURE_UNAVAILABLE;
                if (conflict.moveToFirst()) return RenameResult.FAILURE_NAME_CONFLICT;
            }
            var values = new ContentValues();
            values.put(MediaColumns.DISPLAY_NAME, name);
            values.put(MediaColumns.MIME_TYPE, mimeType);
            return resolver.update(
                            uri, values, selection, selectionArgs(context, mimeType, currentName))
                            == 1
                    ? RenameResult.SUCCESS
                    : RenameResult.FAILURE_UNAVAILABLE;
        } catch (SecurityException failure) {
            Log.w(TAG, "Could not rename published download", failure);
            return RenameResult.FAILURE_UNAVAILABLE;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not rename published download", failure);
            return RenameResult.FAILURE_UNKNOWN;
        }
    }

    private static String selection(String mimeType, boolean includePending) {
        String owned = MediaColumns.OWNER_PACKAGE_NAME + " = ? AND "
                + MediaColumns.RELATIVE_PATH + " = ? AND ";
        if (!includePending) owned += MediaColumns.IS_PENDING + " = 0 AND ";
        if (PageArchiveStore.MIME_TYPE.equals(mimeType)) {
            return owned + MediaColumns.MIME_TYPE + " IN (?, 'application/octet-stream')";
        }
        return owned + MediaColumns.MIME_TYPE + " = ?";
    }

    private static String[] selectionArgs(Context context, String mimeType) {
        return new String[] {context.getPackageName(), RELATIVE_PATH + "/", mimeType};
    }

    private static String[] selectionArgs(Context context, String mimeType, String displayName) {
        return new String[] {context.getPackageName(), RELATIVE_PATH + "/", mimeType, displayName};
    }

    static boolean publish(
            Context context,
            InputStream input,
            String name,
            String mimeType,
            @Nullable String url) {
        return publishEntry(context, input, name, mimeType, url) != null;
    }

    static @Nullable Uri publishEntry(
            Context context,
            InputStream input,
            String name,
            String mimeType,
            @Nullable String url) {
        return publishEntry(context, input, name, mimeType, url, unused -> true);
    }

    static @Nullable Uri publishEntry(
            Context context,
            InputStream input,
            String name,
            String mimeType,
            @Nullable String url,
            Predicate<Uri> preparePublication) {
        return publishEntry(
                context, name, mimeType, url, output -> FileUtils.copy(input, output) != 0,
                preparePublication);
    }

    static boolean publish(Context context, String name, String mimeType, ContentWriter writer) {
        return publishEntry(context, name, mimeType, null, writer, unused -> true) != null;
    }

    private static @Nullable Uri publishEntry(
            Context context,
            String name,
            String mimeType,
            @Nullable String url,
            ContentWriter writer,
            Predicate<Uri> preparePublication) {
        var resolver = context.getContentResolver();
        @Nullable Uri entry = null;
        boolean published = false;
        try {
            var values = new ContentValues();
            values.put(MediaColumns.DISPLAY_NAME, name);
            values.put(MediaColumns.MIME_TYPE, mimeType);
            values.put(MediaColumns.RELATIVE_PATH, RELATIVE_PATH);
            values.put(MediaColumns.IS_PENDING, 1);
            if (url != null) values.put(DownloadColumns.DOWNLOAD_URI, url);
            entry = resolver.insert(COLLECTION, values);
            if (entry == null) return null;
            try (var output = resolver.openOutputStream(entry, "w")) {
                if (output == null || !writer.write(output)) return null;
            }
            if (!preparePublication.test(entry)) return null;
            values.clear();
            values.put(MediaColumns.IS_PENDING, 0);
            published = resolver.update(entry, values, null, null) == 1;
            return published ? entry : null;
        } catch (IOException | RuntimeException failure) {
            Log.w(TAG, "Could not publish download", failure);
            return null;
        } finally {
            if (entry != null && !published) {
                try {
                    resolver.delete(entry, null, null);
                } catch (RuntimeException failure) {
                    Log.w(TAG, "Could not delete incomplete download", failure);
                }
            }
        }
    }
}

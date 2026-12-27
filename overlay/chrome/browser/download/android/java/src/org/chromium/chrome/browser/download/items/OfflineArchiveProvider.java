package org.chromium.chrome.browser.download.items;

import android.content.ContentProvider;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.io.FileNotFoundException;
import java.util.Objects;

@NullMarked
public final class OfflineArchiveProvider extends ContentProvider {
    private static final String AUTHORITY_SUFFIX = ".OfflineArchiveProvider";

    public static Uri getPlaybackUri(Context context, Uri archive) {
        return PrivatePageArchiveStore.isArchiveUri(context, archive)
                ? archive
                : playbackUri(context, ContentUris.parseId(archive));
    }

    static Uri.Builder contentUri(Context context) {
        return new Uri.Builder()
                .scheme("content")
                .authority(context.getPackageName() + AUTHORITY_SUFFIX);
    }

    private static Uri playbackUri(Context context, long id) {
        return contentUri(context)
                .appendPath(Long.toString(id))
                .appendPath("archive.mht")
                .build();
    }

    private static @Nullable Uri resolveArchive(Context context, Uri link) {
        var path = link.getPathSegments();
        if (path.size() != 2) return null;
        try {
            long id = Long.parseLong(path.get(0));
            if (id <= 0 || !playbackUri(context, id).equals(link)) return null;
            return ContentUris.withAppendedId(PublishedDownloadStore.COLLECTION, id);
        } catch (NumberFormatException invalidId) {
            return null;
        }
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public @Nullable String getType(Uri uri) {
        var context = Objects.requireNonNull(getContext());
        return PrivatePageArchiveStore.isArchiveUri(context, uri)
                        || resolveArchive(context, uri) != null
                ? PageArchiveStore.MIME_TYPE
                : null;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        var context = Objects.requireNonNull(getContext());
        if (!"r".equals(mode)) throw new FileNotFoundException();
        if (PrivatePageArchiveStore.isArchiveUri(context, uri)) {
            var entry = PrivatePageArchiveStore.read(context, uri);
            if (entry == null) throw new FileNotFoundException();
            return ParcelFileDescriptor.open(entry.file(), ParcelFileDescriptor.MODE_READ_ONLY);
        }
        Uri archive = resolveArchive(context, uri);
        if (archive == null || !PageArchiveStore.isPublishedArchive(context, archive)) {
            throw new FileNotFoundException();
        }
        var fd = context.getContentResolver().openFileDescriptor(archive, "r");
        if (fd == null) throw new FileNotFoundException();
        return fd;
    }

    @Override
    public @Nullable Cursor query(
            Uri uri,
            String @Nullable [] projection,
            @Nullable String selection,
            String @Nullable [] selectionArgs,
            @Nullable String sortOrder) {
        return null;
    }

    @Override
    public @Nullable Uri insert(Uri uri, @Nullable ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(
            Uri uri,
            @Nullable ContentValues values,
            @Nullable String selection,
            String @Nullable [] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, @Nullable String selection, String @Nullable [] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}

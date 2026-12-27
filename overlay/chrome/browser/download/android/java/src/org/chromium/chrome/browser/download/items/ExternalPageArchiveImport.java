package org.chromium.chrome.browser.download.items;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Process;
import android.os.storage.StorageManager;
import android.provider.OpenableColumns;

import org.chromium.base.Log;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import java.util.regex.Pattern;

@NullMarked
final class ExternalPageArchiveImport {
    private static final String TAG = "ArchiveImport";
    private static final int MAX_HEADER_SIZE = 64 * 1024;
    private static final Pattern RELATED_TYPE = Pattern.compile(
            "(?im)^Content-Type:[\\t ]*multipart/related(?:[\\t ;\\r\\n]|$)");

    record StagedArchive(File file, String title) {
        @Nullable Uri publish(Context context, String profileName) {
            try {
                return PrivatePageArchiveStore.save(
                        context,
                        file,
                        UUID.randomUUID().toString(),
                        profileName,
                        "",
                        PageArchiveStore.trimPageTitle(title),
                        null,
                        null,
                        true,
                        () -> true);
            } finally {
                deleteStagedFile(file);
            }
        }
    }

    private ExternalPageArchiveImport() {}

    static @Nullable StagedArchive copy(Context context, Uri source) {
        File staged = null;
        try (var stream = openSource(context, source)) {
            if (stream == null) return null;
            var input = new BufferedInputStream(stream);
            if (!hasMhtmlHeader(input)) return null;
            staged = File.createTempFile("external-archive-", ".mhtml", context.getCacheDir());
            Files.copy(input, staged.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return new StagedArchive(staged, readTitle(context, source));
        } catch (IOException | RuntimeException failure) {
            if (staged != null) deleteStagedFile(staged);
            Log.w(TAG, "Could not read the selected offline archive", failure);
            return null;
        }
    }

    private static boolean hasMhtmlHeader(BufferedInputStream input) throws IOException {
        byte[] header = new byte[MAX_HEADER_SIZE];
        input.mark(header.length);
        int lineLength = 0;
        for (int index = 0; index < header.length; index++) {
            int value = input.read();
            if (value == -1) return false;
            header[index] = (byte) value;
            if (value == '\n') {
                if (lineLength == 0) {
                    input.reset();
                    String fields = new String(header, 0, index, StandardCharsets.ISO_8859_1);
                    return RELATED_TYPE.matcher(fields.replaceAll("\\r?\\n[\\t ]+", " ")).find();
                }
                lineLength = 0;
            } else if (value != '\r') {
                lineLength++;
            }
        }
        return false;
    }

    private static @Nullable InputStream openSource(Context context, Uri source) throws IOException {
        if ("content".equals(source.getScheme())) {
            if (context.checkUriPermission(
                            source, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    != PackageManager.PERMISSION_GRANTED) {
                return null;
            }
            return context.getContentResolver().openInputStream(source);
        }
        if (!"file".equals(source.getScheme())) return null;
        String authority = source.getAuthority();
        String path = source.getPath();
        if (path == null || (authority != null && !authority.isEmpty() && !"localhost".equals(authority))) {
            return null;
        }
        File file = new File(path).getCanonicalFile();
        return file.isFile() && isSharedStorageFile(context, file) ? new FileInputStream(file) : null;
    }

    private static boolean isSharedStorageFile(Context context, File file) throws IOException {
        if (isUnderSharedRoot(file, Environment.getExternalStorageDirectory())) return true;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false;
        var manager = context.getSystemService(StorageManager.class);
        if (manager == null) return false;
        for (var volume : manager.getStorageVolumes()) {
            File root = volume.getDirectory();
            if (root != null && isUnderSharedRoot(file, root)) return true;
        }
        return false;
    }

    private static boolean isUnderSharedRoot(File file, File root) throws IOException {
        var path = file.toPath();
        var directory = root.getCanonicalFile().toPath();
        return path.startsWith(directory) && !path.startsWith(directory.resolve("Android"));
    }

    private static String readTitle(Context context, Uri source) {
        if ("content".equals(source.getScheme())) {
            try (var cursor = context.getContentResolver().query(
                    source, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    String title = cursor.getString(0);
                    if (title != null && !title.trim().isEmpty()) return title;
                }
            } catch (RuntimeException failure) {
                Log.w(TAG, "Could not read the external archive name", failure);
            }
        }
        String name = source.getLastPathSegment();
        return name == null ? "" : name;
    }

    private static void deleteStagedFile(File file) {
        if (file.exists() && !file.delete()) Log.w(TAG, "Could not remove temporary archive");
    }
}

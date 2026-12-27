package org.chromium.chrome.browser.download.items;

import android.content.Context;
import android.net.Uri;
import android.text.format.DateUtils;

import org.json.JSONException;
import org.json.JSONObject;

import org.chromium.base.Log;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;

@NullMarked
final class PrivatePageArchiveStore {
    private static final String TAG = "PrivatePageArchive";
    private static final String DIRECTORY = "Offline Pages/archives/Vium";
    private static final String FILE_NAME = "archive.mht";
    private static final String METADATA = "metadata.json";
    private static final String PENDING_SUFFIX = ".pending";
    private static final String RECENT_TAB_INDEX = "vium_recent_tab_archives";
    private static final long AUTO_EXPIRATION_MILLIS = 30 * DateUtils.DAY_IN_MILLIS;
    private static final long BOOKMARK_EXPIRATION_MILLIS = 7 * DateUtils.DAY_IN_MILLIS;

    record Entry(
            Uri uri, File file, String profile, String url, String title, long created,
            @Nullable String bookmarkId, @Nullable Integer recentTabId, boolean imported) {}

    private PrivatePageArchiveStore() {}

    static boolean isArchiveUri(Context context, Uri uri) {
        return idFromUri(context, uri) != null;
    }

    static Uri getUri(Context context, String id) {
        return OfflineArchiveProvider.contentUri(context)
                .appendPath("private")
                .appendPath(id)
                .appendPath(FILE_NAME)
                .build();
    }

    private static @Nullable String idFromUri(Context context, Uri uri) {
        var path = uri.getPathSegments();
        if (path.size() != 3 || !isRequestId(path.get(1))) return null;
        return getUri(context, path.get(1)).equals(uri) ? path.get(1) : null;
    }

    private static boolean isRequestId(String id) {
        try {
            return UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException invalidId) {
            return false;
        }
    }

    private static File directory(Context context) {
        return new File(context.getCacheDir(), DIRECTORY);
    }

    static @Nullable Entry read(Context context, Uri uri) {
        String id = idFromUri(context, uri);
        if (id == null) return null;
        var entry = readEntry(context, new File(directory(context), id));
        return entry == null || isExpired(entry) ? null : entry;
    }

    private static @Nullable Entry readEntry(Context context, File directory) {
        var archive = new File(directory, FILE_NAME);
        if (!archive.isFile() || archive.length() == 0) return null;
        try {
            var metadata = new JSONObject(new String(
                    Files.readAllBytes(new File(directory, METADATA).toPath()),
                    StandardCharsets.UTF_8));
            return new Entry(
                    getUri(context, directory.getName()),
                    archive,
                    metadata.getString("profile"),
                    metadata.getString("url"),
                    metadata.getString("title"),
                    metadata.getLong("created"),
                    metadata.optString("bookmarkId", null),
                    metadata.has("recentTabId") ? metadata.getInt("recentTabId") : null,
                    metadata.optBoolean("imported"));
        } catch (IOException | JSONException failure) {
            Log.w(TAG, "Could not read the automatic archive metadata", failure);
            return null;
        }
    }

    static @Nullable Uri save(
            Context context,
            File archive,
            String id,
            String profile,
            String url,
            String title,
            @Nullable String bookmarkId,
            @Nullable Integer recentTabId,
            boolean imported,
            BooleanSupplier canPublish) {
        if (!isRequestId(id) || !archive.isFile() || archive.length() == 0) return null;
        File root = directory(context);
        File completed = new File(root, id);
        File pending = new File(root, id + PENDING_SUFFIX);
        try {
            if (!root.isDirectory() && !root.mkdirs()) return null;
            if (completed.exists()) {
                var current = readEntry(context, completed);
                return current != null
                                && !isExpired(current)
                                && profile.equals(current.profile())
                                && url.equals(current.url())
                                && Objects.equals(bookmarkId, current.bookmarkId())
                                && Objects.equals(recentTabId, current.recentTabId())
                                && imported == current.imported()
                        ? current.uri()
                        : null;
            }
            removeEntry(pending);
            if (!pending.mkdir()) return null;
            var metadata = new JSONObject()
                    .put("profile", profile)
                    .put("url", url)
                    .put("title", title)
                    .put("bookmarkId", bookmarkId)
                    .put("recentTabId", recentTabId)
                    .put("imported", imported)
                    .put("created", System.currentTimeMillis());
            Files.write(new File(pending, METADATA).toPath(),
                    metadata.toString().getBytes(StandardCharsets.UTF_8));
            if (!canPublish.getAsBoolean()
                    || !archive.renameTo(new File(pending, FILE_NAME))
                    || !canPublish.getAsBoolean()
                    || !pending.renameTo(completed)) {
                return null;
            }
            if (recentTabId != null) {
                if (!indexRecentTabArchive(context, profile, recentTabId, id)) {
                    removeEntry(completed);
                    return null;
                }
            } else {
                prune(context, readEntry(context, completed));
            }
            return getUri(context, id);
        } catch (IOException | JSONException | RuntimeException failure) {
            Log.w(TAG, "Could not publish the automatic archive", failure);
            return null;
        } finally {
            removeEntry(pending);
        }
    }

    static void prune(Context context, @Nullable Entry replacement) {
        File[] directories = directory(context).listFiles();
        if (directories == null) return;
        for (var candidate : directories) {
            String id = candidate.getName();
            if (id.endsWith(PENDING_SUFFIX)
                    && isRequestId(id.substring(0, id.length() - PENDING_SUFFIX.length()))) {
                removeEntry(candidate);
                continue;
            }
            if (!isRequestId(id)) continue;
            var entry = readEntry(context, candidate);
            if (entry != null
                    && (isExpired(entry)
                            || (replacement != null && replaces(replacement, entry)))) {
                removeEntry(candidate);
            }
        }
    }

    private static boolean replaces(Entry replacement, Entry entry) {
        if (replacement.imported() || entry.imported() || replacement.uri().equals(entry.uri())
                || !replacement.profile().equals(entry.profile())) {
            return false;
        }
        if (entry.recentTabId() != null) return false;
        if (replacement.bookmarkId() == null) {
            return entry.bookmarkId() == null && replacement.url().equals(entry.url());
        }
        return entry.bookmarkId() != null
                && (replacement.bookmarkId().equals(entry.bookmarkId())
                        || replacement.url().equals(entry.url()));
    }

    static boolean removeBookmark(
            Context context, String profile, String bookmarkId, @Nullable String currentUrl) {
        File[] directories = directory(context).listFiles();
        if (directories == null) return false;
        boolean removed = false;
        for (var directory : directories) {
            if (!isRequestId(directory.getName())) continue;
            var entry = readEntry(context, directory);
            if (entry == null || !profile.equals(entry.profile())
                    || !bookmarkId.equals(entry.bookmarkId()) || entry.url().equals(currentUrl)) {
                continue;
            }
            removeEntry(directory);
            removed = true;
        }
        return removed;
    }

    static Map<String, Uri> readProfile(Context context, String profile) {
        var latest = new HashMap<String, Entry>();
        var result = new HashMap<String, Uri>();
        for (var entry : readProfileEntries(context, profile)) {
            if (entry.recentTabId() != null) continue;
            var existing = latest.get(entry.url());
            if (existing == null || existing.created() < entry.created()) {
                latest.put(entry.url(), entry);
            }
        }
        latest.forEach((url, entry) -> result.put(url, entry.uri()));
        return result;
    }

    static List<Entry> findByUrl(
            Context context, String profile, String url, @Nullable Integer tabId) {
        var matches = readProfileEntries(context, profile);
        matches.removeIf(entry -> !url.equals(entry.url()) || entry.recentTabId() != null);
        if (tabId != null) {
            var index = context.getSharedPreferences(RECENT_TAB_INDEX, Context.MODE_PRIVATE);
            String id = index.getString(recentTabKey(profile, tabId), null);
            if (id != null && isRequestId(id)) {
                var recent = read(context, getUri(context, id));
                if (recent != null && profile.equals(recent.profile()) && url.equals(recent.url())
                        && tabId.equals(recent.recentTabId())) {
                    matches.add(recent);
                }
            }
        }
        matches.sort(Comparator.comparingLong(Entry::created).reversed());
        return matches;
    }

    static List<Entry> readBookmarkArchives(Context context, String profile) {
        var bookmarks = readProfileEntries(context, profile);
        bookmarks.removeIf(entry -> entry.bookmarkId() == null);
        return bookmarks;
    }

    static void removeArchive(Entry entry) {
        removeEntry(Objects.requireNonNull(entry.file().getParentFile()));
    }

    static void removeRecentTabArchive(Context context, String profile, int tabId) {
        var index = context.getSharedPreferences(RECENT_TAB_INDEX, Context.MODE_PRIVATE);
        String key = recentTabKey(profile, tabId);
        String id = index.getString(key, null);
        if (id == null) return;
        removeRecentTabEntry(context, profile, tabId, id);
        index.edit().remove(key).apply();
    }

    private static boolean indexRecentTabArchive(Context context, String profile, int tabId, String id) {
        var index = context.getSharedPreferences(RECENT_TAB_INDEX, Context.MODE_PRIVATE);
        String key = recentTabKey(profile, tabId);
        String previous = index.getString(key, null);
        if (!index.edit().putString(key, id).commit()) return false;
        if (previous != null && !id.equals(previous)) {
            removeRecentTabEntry(context, profile, tabId, previous);
        }
        return true;
    }

    private static void removeRecentTabEntry(Context context, String profile, int tabId, String id) {
        if (isRequestId(id)) {
            var entry = readEntry(context, new File(directory(context), id));
            if (entry != null && profile.equals(entry.profile())
                    && Objects.equals(entry.recentTabId(), tabId)) {
                removeArchive(entry);
            }
        }
    }

    private static String recentTabKey(String profile, int tabId) {
        return profile + ":" + tabId;
    }

    private static List<Entry> readProfileEntries(Context context, String profile) {
        var entries = new ArrayList<Entry>();
        File[] directories = directory(context).listFiles();
        if (directories == null) return entries;
        for (var directory : directories) {
            if (!isRequestId(directory.getName())) continue;
            var entry = readEntry(context, directory);
            if (entry != null && !entry.imported()
                    && !isExpired(entry) && profile.equals(entry.profile())) {
                entries.add(entry);
            }
        }
        return entries;
    }

    private static void removeEntry(File directory) {
        if (!directory.isDirectory()) return;
        for (String name : new String[] {METADATA, FILE_NAME}) {
            File file = new File(directory, name);
            if (file.exists() && !file.delete()) Log.w(TAG, "Could not remove old archive data");
        }
        if (!directory.delete()) Log.w(TAG, "Could not remove old archive directory");
    }

    private static boolean isExpired(Entry entry) {
        long expiration = entry.bookmarkId() == null
                ? AUTO_EXPIRATION_MILLIS : BOOKMARK_EXPIRATION_MILLIS;
        return System.currentTimeMillis() - entry.created() >= expiration;
    }
}

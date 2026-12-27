package org.chromium.chrome.browser.download.items;

import android.content.ContentUris;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.MediaStore.DownloadColumns;
import android.provider.MediaStore.MediaColumns;

import org.chromium.base.Log;
import org.chromium.base.ThreadUtils;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.SequencedTaskRunner;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.NavigationRequest;
import org.chromium.chrome.browser.engine.PageDownloadRequest;
import org.chromium.chrome.browser.engine.PageLoadObserver;
import org.chromium.chrome.browser.engine.PageSession;
import org.chromium.chrome.browser.engine.PageSessionFactory;
import org.chromium.chrome.browser.engine.PrimaryPageNavigation;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Pattern;

@NullMarked
public final class PageArchiveStore {
    public static final String MIME_TYPE = "multipart/related";

    private static final String TAG = "PageArchiveStore";
    private static final int MAX_TITLE_LENGTH = 100;
    private static final int MAX_TITLE_BYTES = 240;
    private static final long LINK_LOAD_TIMEOUT_MILLIS = 60_000L;
    private static final String ARCHIVE_URL_PREFIX = PublishedDownloadStore.COLLECTION + "/";
    private static final String PROFILE_PREFERENCES = "vium_page_archive_profiles";
    private static final String PUBLICATION_KEY_PREFIX = "request_";
    private static final Pattern ARCHIVE_EXTENSION =
            Pattern.compile("(\\.mht(?:ml)?)(?: \\([1-9][0-9]*\\))?\\z");
    private static final SequencedTaskRunner sArchiveWrites =
            PostTask.createSequencedTaskRunner(TaskTraits.USER_VISIBLE_MAY_BLOCK);
    private static final String[] ARCHIVE_COLUMNS = {
        MediaColumns._ID,
        MediaColumns.DISPLAY_NAME,
        DownloadColumns.DOWNLOAD_URI,
        MediaColumns.DATE_ADDED
    };

    private PageArchiveStore() {}

    public static boolean isArchiveUrl(String url) {
        if (!url.startsWith(ARCHIVE_URL_PREFIX)) return false;
        Uri uri = Uri.parse(url);
        try {
            long id = ContentUris.parseId(uri);
            return id > 0
                    && ContentUris.withAppendedId(PublishedDownloadStore.COLLECTION, id)
                            .equals(uri);
        } catch (NumberFormatException invalidUri) {
            return false;
        }
    }

    public static boolean isArchiveUrl(Context context, String url) {
        return isArchiveUrl(url) || isPrivateArchiveUrl(context, url);
    }

    public static boolean isPrivateArchiveUrl(Context context, String url) {
        return PrivatePageArchiveStore.isArchiveUri(context, Uri.parse(url));
    }

    public record ArchiveDetails(
            String title, @Nullable String sourceUrl, @Nullable File privateFile,
            long createdMillis, boolean imported) {}

    public static @Nullable ArchiveDetails readArchive(
            Context context, Uri uri, String profileName) {
        if (PrivatePageArchiveStore.isArchiveUri(context, uri)) {
            var entry = PrivatePageArchiveStore.read(context, uri);
            return entry != null && profileName.equals(entry.profile())
                    ? new ArchiveDetails(
                            entry.title(),
                            entry.imported() ? null : entry.url(),
                            entry.file(),
                            entry.created(),
                            entry.imported())
                    : null;
        }
        if (!isArchiveUrl(uri.toString())) return null;
        try (var cursor = PublishedDownloadStore.query(
                context, uri, new String[] {
                    MediaColumns.DISPLAY_NAME, DownloadColumns.DOWNLOAD_URI, MediaColumns.DATE_ADDED
                },
                MIME_TYPE)) {
            if (cursor == null || !cursor.moveToFirst()) return null;
            String name = cursor.getString(0);
            String extension = archiveExtension(name);
            if (extension == null) return null;
            return new ArchiveDetails(
                    name.substring(0, name.lastIndexOf(extension)),
                    cursor.getString(1), null, cursor.getLong(2) * 1000L, false);
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not read the published archive metadata", failure);
            return null;
        }
    }

    public static boolean isPublishedArchive(Context context, Uri uri) {
        if (!isArchiveUrl(uri.toString())) return false;
        try (var cursor =
                PublishedDownloadStore.query(
                        context, uri, new String[] {MediaColumns.DISPLAY_NAME}, MIME_TYPE)) {
            return cursor != null && cursor.moveToFirst() && isArchiveName(cursor.getString(0));
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not query web archive", failure);
            return false;
        }
    }

    static boolean isArchiveName(@Nullable String name) {
        return archiveExtension(name) != null;
    }

    static @Nullable String archiveExtension(@Nullable String name) {
        if (name == null) return null;
        var match = ARCHIVE_EXTENSION.matcher(name);
        return match.find() && match.start() > 0 ? match.group(1) : null;
    }

    public static void save(
            Context context,
            PageSession page,
            String profileName,
            String title,
            String url,
            BooleanSupplier isDownloadAllowed,
            Consumer<@Nullable Uri> onComplete) {
        save(context, page, profileName, title, url, url, isDownloadAllowed, null, onComplete);
    }

    public static void saveBookmark(
            Context context,
            PageSession page,
            String profileName,
            String title,
            String url,
            String bookmarkId,
            BooleanSupplier isDownloadAllowed) {
        save(
                context,
                page,
                profileName,
                title,
                url,
                withoutFragment(url),
                isDownloadAllowed,
                new QueuedPublication(
                        UUID.randomUUID().toString(), false, bookmarkId, null, () -> true),
                unused -> {});
    }

    public static void saveRecentTab(
            Context context,
            PageSession page,
            String profileName,
            int tabId,
            String title,
            String url,
            BooleanSupplier canSave,
            Consumer<@Nullable Uri> onComplete) {
        save(
                context,
                page,
                profileName,
                title,
                url,
                withoutFragment(url),
                canSave,
                new QueuedPublication(UUID.randomUUID().toString(), false, null, tabId, () -> true),
                onComplete);
    }

    public static void removeRecentTabArchive(Context context, String profileName, int tabId) {
        sArchiveWrites.execute(
                () -> PrivatePageArchiveStore.removeRecentTabArchive(context, profileName, tabId));
    }

    public static void removeBookmarkArchive(
            Context context, String profileName, String bookmarkId, @Nullable String currentUrl) {
        sArchiveWrites.execute(
                () -> {
                    String url = currentUrl == null ? null : withoutFragment(currentUrl);
                    if (PrivatePageArchiveStore.removeBookmark(context, profileName, bookmarkId, url)) {
                        notifyPrivateArchiveChange(context);
                    }
                });
    }

    public static void removeUnmatchedBookmarkArchives(
            Context context, String profileName, BiPredicate<String, String> retainArchive) {
        sArchiveWrites.execute(
                () -> {
                    var archives = PrivatePageArchiveStore.readBookmarkArchives(context, profileName);
                    if (archives.isEmpty()) return;
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> {
                                archives.removeIf(archive -> archive.bookmarkId() != null
                                        && retainArchive.test(archive.bookmarkId(), archive.url()));
                                if (archives.isEmpty()) return;
                                sArchiveWrites.execute(
                                        () -> {
                                            archives.forEach(PrivatePageArchiveStore::removeArchive);
                                            notifyPrivateArchiveChange(context);
                                        });
                            });
                });
    }

    private static void notifyPrivateArchiveChange(Context context) {
        try {
            context.getContentResolver().notifyChange(
                    OfflineArchiveProvider.contentUri(context).build(), null, 0);
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not announce an archive change", failure);
        }
    }

    public static void saveLink(
            Context context,
            PageSessionFactory factory,
            String profileName,
            String url,
            BooleanSupplier isDownloadAllowed,
            Consumer<Boolean> onComplete) {
        ThreadUtils.checkUiThread();
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            onComplete.accept(false);
            return;
        }
        new LinkArchiveCapture(
                        context.getApplicationContext(),
                        profileName,
                        url,
                        isDownloadAllowed,
                        null,
                        false,
                        () -> true,
                        onComplete)
                .start(factory);
    }

    public static Runnable saveQueuedLink(
            Context context,
            PageSessionFactory factory,
            String profileName,
            String url,
            String requestId,
            boolean autoFetch,
            BooleanSupplier isDownloadAllowed,
            BooleanSupplier isStillQueued,
            Consumer<Boolean> onComplete) {
        ThreadUtils.checkUiThread();
        var capture =
                new LinkArchiveCapture(
                        context.getApplicationContext(),
                        profileName,
                        url,
                        isDownloadAllowed,
                        requestId,
                        autoFetch,
                        isStillQueued,
                        onComplete);
        sArchiveWrites.execute(
                () -> {
                    var state = recoverPublication(context, profileName, url, requestId, autoFetch);
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> {
                                switch (state) {
                                    case PUBLISHED -> capture.finish(true);
                                    case RETRY -> capture.finish(false);
                                    case READY -> capture.start(factory);
                                }
                            });
                });
        return capture::cancel;
    }

    public static void forgetQueuedPublication(Context context, String requestId) {
        sArchiveWrites.execute(
                () -> getProfilePreferences(context)
                        .edit()
                        .remove(publicationKey(requestId))
                        .remove(publicationTitleKey(requestId))
                        .apply());
    }

    public record PublishedRequest(Uri uri, @Nullable String pageTitle) {}

    public static @Nullable PublishedRequest readPublishedRequest(Context context, String requestId) {
        try {
            var archive = PrivatePageArchiveStore.read(
                    context, PrivatePageArchiveStore.getUri(context, requestId));
            if (archive != null) return new PublishedRequest(archive.uri(), archive.title());
            var preferences = getProfilePreferences(context);
            String id = preferences.getString(publicationKey(requestId), null);
            if (id == null) return null;
            Uri uri = ContentUris.withAppendedId(PublishedDownloadStore.COLLECTION, Long.parseLong(id));
            return isPublishedArchive(context, uri)
                    ? new PublishedRequest(uri, preferences.getString(publicationTitleKey(requestId), null))
                    : null;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not resolve the published archive", failure);
            return null;
        }
    }

    public static void prunePrivateArchives(Context context) {
        sArchiveWrites.execute(() -> PrivatePageArchiveStore.prune(context, null));
    }

    public static void importArchive(
            Context context, Uri source, String profileName, Consumer<@Nullable Uri> onComplete) {
        var application = context.getApplicationContext();
        PostTask.postTask(
                TaskTraits.USER_VISIBLE_MAY_BLOCK,
                () -> {
                    var staged = ExternalPageArchiveImport.copy(application, source);
                    if (staged == null) {
                        PostTask.postTask(TaskTraits.UI_DEFAULT, () -> onComplete.accept(null));
                        return;
                    }
                    sArchiveWrites.execute(
                            () -> {
                                Uri imported = staged.publish(application, profileName);
                                PostTask.postTask(
                                        TaskTraits.UI_DEFAULT, () -> onComplete.accept(imported));
                            });
                });
    }

    private static void save(
            Context context,
            PageSession page,
            String profileName,
            String title,
            String pageUrl,
            String sourceUrl,
            BooleanSupplier isDownloadAllowed,
            @Nullable QueuedPublication publication,
            Consumer<@Nullable Uri> onComplete) {
        ThreadUtils.checkUiThread();
        var application = context.getApplicationContext();
        var archive = new File(application.getCacheDir(), "page-" + UUID.randomUUID() + ".mhtml");
        page.saveOfflinePage(
                archive,
                pageUrl,
                saved -> {
                    boolean shouldPublish = saved && isDownloadAllowed.getAsBoolean();
                    sArchiveWrites.execute(
                            () -> {
                                Uri published = null;
                                if (shouldPublish && (publication == null
                                        || publication.canPublish().getAsBoolean())) {
                                    published = publish(
                                            application, archive, profileName, title, sourceUrl, publication);
                                }
                                if (archive.exists() && !archive.delete()) {
                                    Log.w(TAG, "Could not delete temporary web archive");
                                }
                                Uri result = published;
                                PostTask.postTask(
                                        TaskTraits.UI_DEFAULT, () -> onComplete.accept(result));
                            });
                });
    }

    private static @Nullable Uri publish(
            Context context,
            File archive,
            String profileName,
            String title,
            String url,
            @Nullable QueuedPublication publication) {
        if (!archive.isFile() || archive.length() == 0) return null;
        if (publication != null && (publication.autoFetch() || publication.bookmarkId() != null
                || publication.recentTabId() != null)) {
            Uri entry = PrivatePageArchiveStore.save(
                    context,
                    archive,
                    publication.id(),
                    profileName,
                    url,
                    trimPageTitle(title),
                    publication.bookmarkId(),
                    publication.recentTabId(),
                    false,
                    publication.canPublish());
            if (entry != null && publication.recentTabId() == null) {
                try {
                    context.getContentResolver().notifyChange(entry, null, 0);
                } catch (RuntimeException failure) {
                    Log.w(TAG, "Could not announce a new automatic archive", failure);
                }
            }
            return entry;
        }
        try (var input = new FileInputStream(archive)) {
            String name = availableArchiveName(context, title);
            if (name == null) return null;
            Uri entry =
                    PublishedDownloadStore.publishEntry(
                            context,
                            input,
                            name,
                            MIME_TYPE,
                            url,
                            draft -> publication == null
                                    || (publication.canPublish().getAsBoolean()
                                            && recordDraft(
                                                    context, draft, profileName, publication.id(), title)));
            if (entry == null) return null;
            if (publication == null) recordArchiveProfile(context, entry, profileName);
            return entry;
        } catch (IOException | RuntimeException failure) {
            Log.w(TAG, "Could not publish web archive", failure);
            return null;
        }
    }

    private enum PublicationState {
        READY,
        PUBLISHED,
        RETRY
    }

    private record QueuedPublication(
            String id, boolean autoFetch, @Nullable String bookmarkId, @Nullable Integer recentTabId,
            BooleanSupplier canPublish) {}

    private static String publicationKey(String requestId) {
        return PUBLICATION_KEY_PREFIX + requestId;
    }

    private static String publicationTitleKey(String requestId) {
        return publicationKey(requestId) + "_title";
    }

    private static boolean recordDraft(
            Context context, Uri entry, String profileName, String requestId, String pageTitle) {
        try (var cursor =
                PublishedDownloadStore.query(
                        context, entry, new String[] {MediaColumns.DATE_ADDED}, MIME_TYPE, true)) {
            if (cursor == null || !cursor.moveToFirst()) return false;
            String id = Long.toString(ContentUris.parseId(entry));
            String stamp =
                    archiveProfileValue(MediaStore.getVersion(context), cursor.getLong(0), profileName);
            return getProfilePreferences(context)
                    .edit()
                    .putString(id, stamp)
                    .putString(publicationKey(requestId), id)
                    .putString(publicationTitleKey(requestId), trimPageTitle(pageTitle))
                    .commit();
        }
    }

    private static PublicationState recoverPublication(
            Context context, String profileName, String url, String requestId, boolean autoFetch) {
        var preferences = getProfilePreferences(context);
        try {
            if (autoFetch) {
                var existing = PrivatePageArchiveStore.read(
                        context, PrivatePageArchiveStore.getUri(context, requestId));
                if (existing != null
                        && profileName.equals(existing.profile())
                        && url.equals(existing.url())) {
                    return PublicationState.PUBLISHED;
                }
            }
            String recordedId = preferences.getString(publicationKey(requestId), null);
            if (recordedId == null) return PublicationState.READY;
            Uri entry =
                    ContentUris.withAppendedId(
                            PublishedDownloadStore.COLLECTION, Long.parseLong(recordedId));
            String[] columns = {
                MediaColumns.DATE_ADDED, MediaColumns.IS_PENDING,
                DownloadColumns.DOWNLOAD_URI, MediaColumns.DISPLAY_NAME
            };
            try (var row = PublishedDownloadStore.query(context, entry, columns, MIME_TYPE, true)) {
                if (row == null) return PublicationState.RETRY;
                if (!row.moveToFirst()
                        || !url.equals(row.getString(2))
                        || !archiveProfileValue(MediaStore.getVersion(context), row.getLong(0), profileName)
                                .equals(preferences.getString(recordedId, null))) {
                    return PublicationState.READY;
                }
                if (row.getInt(1) == 0) {
                    return isArchiveName(row.getString(3))
                            ? PublicationState.PUBLISHED : PublicationState.RETRY;
                }
            }
            return context.getContentResolver().delete(entry, null, null) == 1
                    ? PublicationState.READY : PublicationState.RETRY;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not recover a queued archive", failure);
            return PublicationState.RETRY;
        }
    }

    public static @Nullable Map<String, Uri> readAvailableProfileArchives(
            Context context, String profileName) {
        var archives = readProfileArchives(context, profileName);
        if (archives != null) {
            PrivatePageArchiveStore.readProfile(context, profileName).forEach(archives::putIfAbsent);
        }
        return archives;
    }

    public record OfflineCandidate(Uri uri, String title, long createdMillis, @Nullable String bookmarkId) {}

    public static List<OfflineCandidate> findOfflineCopies(
            Context context, String profileName, String failedUrl) {
        return findOfflineCopies(context, profileName, failedUrl, null);
    }

    public static List<OfflineCandidate> findOfflineCopies(
            Context context, String profileName, String failedUrl, @Nullable Integer tabId) {
        var matches = new ArrayList<OfflineCandidate>();
        String url = withoutFragment(failedUrl);
        var publicArchives = readProfileArchives(context, profileName);
        Uri uri = publicArchives == null ? null : publicArchives.get(url);
        if (uri != null) {
            var archive = readArchive(context, uri, profileName);
            if (archive != null && archive.sourceUrl() != null
                    && url.equals(withoutFragment(archive.sourceUrl()))) {
                matches.add(new OfflineCandidate(uri, archive.title(), archive.createdMillis(), null));
            }
        }
        for (var archive : PrivatePageArchiveStore.findByUrl(context, profileName, url, tabId)) {
            matches.add(new OfflineCandidate(
                    archive.uri(), archive.title(), archive.created(), archive.bookmarkId()));
        }
        matches.sort(Comparator.comparingLong(OfflineCandidate::createdMillis).reversed());
        return matches;
    }

    private static @Nullable String availableArchiveName(Context context, String title) {
        var occupied = new HashSet<String>();
        try (var cursor =
                PublishedDownloadStore.query(
                        context,
                        PublishedDownloadStore.COLLECTION,
                        new String[] {MediaColumns.DISPLAY_NAME},
                        MIME_TYPE)) {
            if (cursor == null) return null;
            while (cursor.moveToNext()) occupied.add(cursor.getString(0));
        }
        String stem = archiveNameStem(title);
        String candidate = stem + ".mht";
        for (int suffix = 1; occupied.contains(candidate); suffix++) {
            candidate = stem + " (" + suffix + ").mht";
        }
        return candidate;
    }

    public static @Nullable Map<String, Uri> readProfileArchives(
            Context context, String profileName) {
        var archives = new HashMap<String, ArchiveEntry>();
        try {
            String version = MediaStore.getVersion(context);
            var preferences = getProfilePreferences(context);
            try (var cursor =
                    PublishedDownloadStore.query(
                            context,
                            PublishedDownloadStore.COLLECTION,
                            ARCHIVE_COLUMNS,
                            MIME_TYPE)) {
                if (cursor == null) return null;
                while (cursor.moveToNext()) {
                    long id = cursor.getLong(0);
                    String name = cursor.getString(1);
                    String url = cursor.getString(2);
                    long created = cursor.getLong(3);
                    if (id <= 0 || !isArchiveName(name) || url == null) continue;
                    if (!archiveProfileValue(version, created, profileName)
                            .equals(preferences.getString(Long.toString(id), null))) {
                        continue;
                    }
                    String page = withoutFragment(url);
                    var existing = archives.get(page);
                    if (existing == null
                            || created > existing.created()
                            || (created == existing.created() && id > existing.id())) {
                        archives.put(page, new ArchiveEntry(id, created));
                    }
                }
            }
            var result = new HashMap<String, Uri>();
            archives.forEach((url, entry) ->
                    result.put(
                            url,
                            ContentUris.withAppendedId(
                                    PublishedDownloadStore.COLLECTION, entry.id())));
            return result;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not query profile web archives", failure);
            return null;
        }
    }

    public static Runnable observeChanges(Context context, Runnable onChanged) {
        ThreadUtils.checkUiThread();
        Context application = context.getApplicationContext();
        var resolver = application.getContentResolver();
        var observer =
                new ContentObserver(new Handler(Looper.getMainLooper())) {
                    @Override
                    public void onChange(boolean selfChange) {
                        onChanged.run();
                    }
                };
        var preferences = getProfilePreferences(application);
        SharedPreferences.OnSharedPreferenceChangeListener listener =
                (unused, key) -> onChanged.run();
        preferences.registerOnSharedPreferenceChangeListener(listener);
        boolean mediaObserverRegistered;
        try {
            resolver.registerContentObserver(PublishedDownloadStore.COLLECTION, true, observer);
            mediaObserverRegistered = true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not observe published web archives", failure);
            mediaObserverRegistered = false;
        }
        boolean privateObserverRegistered;
        try {
            resolver.registerContentObserver(
                    OfflineArchiveProvider.contentUri(application).appendPath("private").build(),
                    true,
                    observer);
            privateObserverRegistered = true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not observe automatic web archives", failure);
            privateObserverRegistered = false;
        }
        boolean unregisterObserver = mediaObserverRegistered || privateObserverRegistered;
        return () -> {
            preferences.unregisterOnSharedPreferenceChangeListener(listener);
            if (unregisterObserver) resolver.unregisterContentObserver(observer);
        };
    }

    public static String withoutFragment(String url) {
        int fragment = url.indexOf('#');
        return fragment < 0 ? url : url.substring(0, fragment);
    }

    private static void recordArchiveProfile(Context context, Uri entry, String profileName) {
        try (var cursor =
                PublishedDownloadStore.query(
                        context, entry, new String[] {MediaColumns.DATE_ADDED}, MIME_TYPE)) {
            if (cursor == null || !cursor.moveToFirst()) return;
            String version = MediaStore.getVersion(context);
            boolean recorded =
                    getProfilePreferences(context)
                            .edit()
                            .putString(
                                    Long.toString(ContentUris.parseId(entry)),
                                    archiveProfileValue(version, cursor.getLong(0), profileName))
                            .commit();
            if (!recorded) Log.w(TAG, "Could not record web archive profile");
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not record web archive profile", failure);
        }
    }

    private static SharedPreferences getProfilePreferences(Context context) {
        return context.getSharedPreferences(PROFILE_PREFERENCES, Context.MODE_PRIVATE);
    }

    private static String archiveProfileValue(String version, long created, String profileName) {
        return version + "\n" + created + "\n" + profileName;
    }

    private record ArchiveEntry(long id, long created) {}

    private static final class LinkArchiveCapture implements PageLoadObserver {
        private final Context mContext;
        private final String mProfileName;
        private final String mSourceUrl;
        private final BooleanSupplier mIsDownloadAllowed;
        private final @Nullable String mRequestId;
        private final boolean mAutoFetch;
        private final BooleanSupplier mIsStillQueued;
        private final Consumer<Boolean> mOnComplete;
        private final Handler mHandler = new Handler(Looper.getMainLooper());
        private final Runnable mLoadTimeout = () -> finish(false);
        private @Nullable PageSession mPage;
        private boolean mArchiving;
        private boolean mFinished;
        private volatile boolean mCancelled;

        LinkArchiveCapture(
                Context context,
                String profileName,
                String sourceUrl,
                BooleanSupplier isDownloadAllowed,
                @Nullable String requestId,
                boolean autoFetch,
                BooleanSupplier isStillQueued,
                Consumer<Boolean> onComplete) {
            mContext = context;
            mProfileName = profileName;
            mSourceUrl = sourceUrl;
            mIsDownloadAllowed = isDownloadAllowed;
            mRequestId = requestId;
            mAutoFetch = autoFetch;
            mIsStillQueued = isStillQueued;
            mOnComplete = onComplete;
        }

        void start(PageSessionFactory factory) {
            if (mFinished) return;
            try {
                var request = new NavigationRequest(mSourceUrl, 0, 0, null, null, true);
                PageSession page = factory.create(mContext, view -> {}, this);
                mPage = page;
                if (!page.canNavigate(request) || !mIsDownloadAllowed.getAsBoolean()) {
                    finish(false);
                    return;
                }
                mHandler.postDelayed(mLoadTimeout, LINK_LOAD_TIMEOUT_MILLIS);
                page.prepareNewPage(true, true).attach();
                page.navigate(request);
            } catch (RuntimeException failure) {
                Log.w(TAG, "Could not load page for archiving", failure);
                finish(false);
            }
        }

        @Override
        public void onPageLoadFinished(String pageUrl) {
            mHandler.post(() -> archive(pageUrl));
        }

        @Override
        public void onPageLoadFailed(String url) {
            mHandler.post(this::failLoad);
        }

        @Override
        public boolean suppressPageJavaScriptDialogs() {
            return true;
        }

        @Override
        public void onPrimaryNavigationFinished(PrimaryPageNavigation navigation) {
            if (navigation.committed() && navigation.errorPage()) {
                mHandler.post(this::failLoad);
            }
        }

        @Override
        public void onPageDownloadRequested(PageDownloadRequest request) {
            mHandler.post(this::failLoad);
        }

        private void archive(String pageUrl) {
            PageSession page = mPage;
            if (mFinished || mArchiving || page == null) return;
            if (!page.canSaveOfflinePage() || !mIsDownloadAllowed.getAsBoolean()) {
                finish(false);
                return;
            }
            mArchiving = true;
            mHandler.removeCallbacks(mLoadTimeout);
            String title = page.getPageTitle();
            save(
                    mContext,
                    page,
                    mProfileName,
                    title == null ? "" : title,
                    pageUrl,
                    mSourceUrl,
                    mIsDownloadAllowed,
                    mRequestId == null
                            ? null
                            : new QueuedPublication(
                                    mRequestId,
                                    mAutoFetch,
                                    null,
                                    null,
                                    () -> !mCancelled && mIsStillQueued.getAsBoolean()),
                    published -> finish(published != null));
        }

        private void failLoad() {
            if (!mArchiving) finish(false);
        }

        private void cancel() {
            mCancelled = true;
            finish(false);
        }

        private void finish(boolean saved) {
            if (mFinished) return;
            mFinished = true;
            mHandler.removeCallbacks(mLoadTimeout);
            PageSession page = mPage;
            mPage = null;
            if (page != null) page.close();
            mOnComplete.accept(saved);
        }
    }

    private static String archiveNameStem(String title) {
        String name = title.trim().replace('/', '_').replace('\\', '_');
        if (name.isEmpty()) name = "page";
        if (name.startsWith(".")) name = "page" + name;
        int end =
                name.offsetByCodePoints(
                        0, Math.min(MAX_TITLE_LENGTH, name.codePointCount(0, name.length())));
        while (name.substring(0, end).getBytes(StandardCharsets.UTF_8).length > MAX_TITLE_BYTES) {
            end = name.offsetByCodePoints(end, -1);
        }
        return name.substring(0, end);
    }

    static String trimPageTitle(String title) {
        int length = Math.min(MAX_TITLE_LENGTH, title.codePointCount(0, title.length()));
        return title.substring(0, title.offsetByCodePoints(0, length));
    }
}

package org.chromium.chrome.browser.local;

import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.chrome.browser.bookmarks.BookmarkModel;
import org.chromium.chrome.browser.history.LocalProfileHistory;
import org.chromium.chrome.browser.history.QueryOptions;
import org.chromium.chrome.browser.history.ViumProfileHistory;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.components.bookmarks.BookmarkId;
import org.chromium.components.bookmarks.BookmarkType;
import org.chromium.url.GURL;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class BrowserData implements LocalProfileHistory.Observer {
    private final File mDirectory;
    private final BookmarkModel mModel;
    private final Map<String, BookmarkId> mFolders = new HashMap<>();
    private final Map<String, BookmarkId> mNodes = new HashMap<>();
    private Consumer<Boolean> mRemoval;
    private final boolean mFeed;
    private final Consumer<BrowserData> mComplete;
    private LocalProfileHistory.Session mSession;
    final Vault snapshot = new Vault();

    BrowserData(Profile profile, boolean feed, Consumer<BrowserData> complete) {
        if (profile.isOffTheRecord()) throw new IllegalArgumentException();
        mDirectory = ProfileManager.requireLocalOriginalProfileDirectory(profile);
        mModel = BookmarkModel.getForProfile(profile);
        mFeed = feed;
        mComplete = complete;
    }

    static boolean web(GURL url) {
        return url != null && url.isValid() && !url.getHost().isEmpty()
                && (url.getScheme().equals("https") || url.getScheme().equals("http"))
                && url.getUsername().isEmpty() && url.getPassword().isEmpty();
    }

    void read(boolean bookmarks, boolean history) {
        mModel.finishLoadingBookmarkModel(() -> {
            try {
                if (bookmarks) {
                    scan("0", mModel.getMobileFolderId(), 0);
                    scan("1", mModel.getDesktopFolderId(), 0);
                    scan("2", mModel.getOtherFolderId(), 0);
                }
                if (history) {
                    mSession = mFeed ? LocalProfileHistory.get().openSession(mDirectory, this)
                            : ViumProfileHistory.archiveSession(mDirectory, this);
                    mSession.queryHistory("", new QueryOptions());
                    return;
                }
            } catch (RuntimeException e) {
                finish(false);
                return;
            }
            finish(true);
        });
    }

    private void scan(String parent, BookmarkId folder, int depth) {
        if (folder == null || (mFeed && snapshot.items.size() >= 500)) return;
        if (depth > 128) throw new IllegalArgumentException();
        mFolders.put(parent, folder);
        Map<List<String>, Integer> duplicates = new HashMap<>();
        for (BookmarkId id : mModel.getChildIds(folder)) {
            if (mFeed && snapshot.items.size() >= 500) break;
            var child = mModel.getBookmarkById(id);
            if (id.getType() != BookmarkType.NORMAL || child == null || child.isManaged()) continue;
            if (!child.isFolder() && !web(child.getUrl())) continue;
            String url = child.isFolder() ? "" : child.getUrl().getSpec();
            String title = child.getTitle();
            int index = duplicates.merge(List.of(title, url), 1, Integer::sum) - 1;
            String key = snapshot.add(new Vault.Item(parent, title, url, index, 0));
            mNodes.put(key, id);
            if (child.isFolder()) scan(key, id, depth + 1);
        }
    }

    private void finish(boolean ok) {
        PostTask.postTask(TaskTraits.UI_DEFAULT, () -> {
            if (mSession != null) mSession.destroy();
            mComplete.accept(ok ? this : null);
        });
    }

    @Override
    public void onQueryComplete(List<LocalProfileHistory.Entry> entries, boolean more) {
        try {
            for (var entry : entries) {
                if (entry.actorVisit() || entry.blocked()) continue;
                entry.timestamps().forEach((url, times) -> {
                    if (!web(url)) return;
                    for (long time : times) {
                        snapshot.add(new Vault.Item("", entry.title(), url.getSpec(), 0, time));
                        if (mFeed) break;
                    }
                });
            }
        } catch (RuntimeException e) {
            finish(false);
            return;
        }
        if (more && !mFeed) {
            PostTask.postTask(TaskTraits.UI_DEFAULT, () -> mSession.queryHistoryContinuation());
        } else {
            finish(true);
        }
    }

    void validateRemovals(Vault remove) {
        var ids = new java.util.HashSet<BookmarkId>();
        remove.items.forEach((key, item) -> {
            if (item.visit()) return;
            BookmarkId id = mNodes.get(key);
            if (id == null) throw new IllegalStateException();
            var child = mModel.getBookmarkById(id);
            if (child == null || !child.isEditable() || !child.getTitle().equals(item.title())
                    || (!child.isFolder() && !child.getUrl().getSpec().equals(item.url()))) {
                throw new IllegalStateException();
            }
            ids.add(id);
        });
        remove.items.forEach((key, item) -> {
            if (item.url().isEmpty() && !ids.containsAll(mModel.getChildIds(mNodes.get(key)))) {
                throw new IllegalStateException();
            }
        });
    }

    void apply(SyncEngine plan, Consumer<Boolean> done) {
        validateRemovals(plan.removeHere);
        merge(plan.incoming);
        var keys = new java.util.ArrayList<>(plan.removeHere.items.keySet());
        java.util.Collections.reverse(keys);
        for (String key : keys) {
            var item = plan.removeHere.items.get(key);
            if (item.visit()) continue;
            BookmarkId id = mNodes.get(key);
            if (item.url().isEmpty() && mModel.getChildCount(id) != 0) throw new IllegalStateException();
            mModel.deleteBookmark(id);
            if (mModel.getBookmarkById(id) != null) throw new IllegalStateException();
        }
        if (plan.removeHere.visits == 0) {
            done.accept(true);
            return;
        }
        mSession = ViumProfileHistory.archiveSession(mDirectory, this);
        mRemoval = done;
        for (var item : plan.removeHere.items.values()) {
            if (!item.visit()) continue;
            GURL url = new GURL(item.url());
            mSession.markItemForRemoval(url, null, Map.of(url, new long[] {item.time()}));
        }
        mSession.removeItems(true);
    }

    void merge(Vault incoming) {
        for (Vault.Item item : incoming.items.values()) {
            if (!item.url().isEmpty() && !web(new GURL(item.url()))) throw new IllegalArgumentException();
        }
        incoming.items.forEach((key, item) -> {
            if (item.visit()) {
                if (!ViumProfileHistory.importVisit(
                        mDirectory, new GURL(item.url()), item.title(), item.time())) {
                    throw new IllegalStateException();
                }
                return;
            }
            BookmarkId parent = mFolders.get(item.parent());
            if (parent == null) throw new IllegalArgumentException();
            int end = mModel.getChildCount(parent);
            BookmarkId id = item.url().isEmpty()
                    ? mModel.addFolder(parent, end, item.title())
                    : mModel.addBookmark(parent, end, item.title(), new GURL(item.url()));
            if (id == null) throw new IllegalStateException();
            if (item.url().isEmpty()) mFolders.put(key, id);
        });
    }

    @Override
    public void onQueryAppsComplete(List<String> appIds) {}

    @Override
    public void onRemoveComplete(boolean succeeded) {
        PostTask.postTask(TaskTraits.UI_DEFAULT, () -> {
            mSession.destroy();
            mRemoval.accept(succeeded);
        });
    }

    @Override
    public void onHistoryDeleted() {}

    @Override
    public void onOtherFormsOfHistory(boolean available) {}
}

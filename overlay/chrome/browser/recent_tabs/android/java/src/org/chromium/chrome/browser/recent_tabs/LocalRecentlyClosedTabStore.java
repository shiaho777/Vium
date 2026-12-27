package org.chromium.chrome.browser.recent_tabs;

import android.util.AtomicFile;

import org.chromium.base.Log;
import org.chromium.base.ObserverList;
import org.chromium.base.StrictModeContext;
import org.chromium.base.ThreadUtils;
import org.chromium.base.Token;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.SavedPageState;
import org.chromium.chrome.browser.engine.SavedPageStateCodec;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabRestoreEntryId;
import org.chromium.chrome.browser.tab.TabSavedPageStateCodec;
import org.chromium.chrome.browser.tab.TabState;
import org.chromium.chrome.browser.tabmodel.TabModel;
import org.chromium.components.tab_groups.TabGroupColorId;
import org.chromium.url.GURL;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

@NullMarked
public final class LocalRecentlyClosedTabStore {
    public record TabGroup(
            @Nullable Token id,
            @Nullable String title,
            @TabGroupColorId int color,
            List<Tab> tabs) {}

    record Group(Token id, String title, @TabGroupColorId int color) {}

    record ClosedTab(
            int sessionId,
            int originalId,
            int index,
            String title,
            GURL url,
            @Nullable Group group,
            @Nullable SavedPageState page,
            boolean pinned,
            int userAgent,
            boolean sensitive,
            int themeColor,
            long lastCommittedTime) {
        RecentlyClosedTab toEntry(long timestamp) {
            return new RecentlyClosedTab(
                    sessionId, timestamp, title, url, group == null ? null : group.id());
        }

        TabState toTabState(boolean restorePinned, long timestamp) {
            var state = new TabState();
            state.url = url;
            state.contentsState = page;
            state.rootId = Tab.INVALID_TAB_ID;
            state.timestampMillis = timestamp;
            state.lastNavigationCommittedTimestampMillis = lastCommittedTime;
            state.isPinned = restorePinned;
            state.userAgent = userAgent;
            state.tabHasSensitiveContent = sensitive;
            state.themeColor = themeColor;
            return state;
        }
    }

    record Closure(int id, long timestamp, List<ClosedTab> tabs) {}

    private record StoredClosure(Closure closure, long bytes) {}

    private static final String TAG = "LocalRecentTabs";
    private static final int FILE_VERSION = 1;
    private static final int MAX_ENTRIES = 25;
    private static final int MAX_TABS_PER_ENTRY = 10_000;
    private static final int MAX_STRING_BYTES = 2 * 1024 * 1024;
    private static final int MAX_TAB_HISTORY_BYTES = 16 * 1024 * 1024;
    private static final int MAX_CLOSURE_HISTORY_BYTES = 24 * 1024 * 1024;
    private static final int MAX_ENTRY_BYTES = 32 * 1024 * 1024;
    private static final long MAX_STORE_BYTES = 64L * 1024 * 1024;
    private static final Pattern ENTRY_FILE =
            Pattern.compile("([1-9][0-9]{0,9})\\.entry(?:\\.bak|\\.new)?");
    private static final Map<Profile, LocalRecentlyClosedTabStore> sStores = new WeakHashMap<>();

    private final File mDirectory;
    private final SavedPageStateCodec mCodec = new TabSavedPageStateCodec();
    private final TreeMap<Integer, StoredClosure> mClosures = new TreeMap<>();
    private final Set<Integer> mRestoring = new HashSet<>();
    private final ObserverList<Runnable> mObservers = new ObserverList<>();
    private int mLastId;
    private boolean mLoaded;

    LocalRecentlyClosedTabStore(File directory) {
        mDirectory = directory;
    }

    static @Nullable LocalRecentlyClosedTabStore forProfile(Profile profile) {
        ThreadUtils.assertOnUiThread();
        if (!profile.isLocalProfile() || profile.isOffTheRecord() || profile.shutdownStarted()) {
            return null;
        }
        File directory = ProfileManager.getLocalOriginalProfileDirectory(profile);
        if (directory == null) return null;
        return sStores.computeIfAbsent(
                profile,
                unused -> new LocalRecentlyClosedTabStore(new File(directory, "recent-tabs")));
    }

    public static @TabRestoreEntryId int save(TabModel model, List<TabGroup> groups) {
        Profile profile = model.getProfile();
        if (profile == null) return TabRestoreEntryId.INVALID_TAB_RESTORE_ENTRY_ID;
        var store = forProfile(profile);
        return store == null
                ? TabRestoreEntryId.INVALID_TAB_RESTORE_ENTRY_ID
                : store.saveClosure(profile, model, groups);
    }

    private @TabRestoreEntryId int saveClosure(
            Profile profile, TabModel model, List<TabGroup> groups) {
        ensureLoaded();
        int id = nextId();
        int historyBytesLeft = MAX_CLOSURE_HISTORY_BYTES;
        List<ClosedTab> tabs = new ArrayList<>();
        for (TabGroup input : groups) {
            Group group =
                    input.id() == null
                            ? null
                            : new Group(input.id(), text(input.title()), input.color());
            for (Tab tab : input.tabs()) {
                if (tab.isOffTheRecord() || tab.getProfile() != profile) continue;
                SavedPageState page = tab.capturePageState();
                String committed = tab.getPageSession().getLastCommittedPageUrl();
                String savedUrl = page == null ? null : page.getVirtualUrlFromState();
                GURL url = committed != null ? new GURL(committed) : tab.getUrl();
                if (committed == null && savedUrl != null && !savedUrl.isEmpty()) {
                    url = new GURL(savedUrl);
                }
                if (!url.isValid() || url.isEmpty() || url.getSpec().length() > MAX_STRING_BYTES)
                    continue;
                if (page != null) {
                    int bytes = page.buffer().remaining();
                    if (page.format() == SavedPageStateCodec.WEBVIEW_FORMAT
                            && bytes > 0
                            && bytes <= MAX_TAB_HISTORY_BYTES
                            && bytes <= historyBytesLeft) {
                        page = page.copyForStorage();
                        historyBytesLeft -= bytes;
                    } else {
                        page = null;
                    }
                }
                tabs.add(
                        new ClosedTab(
                                nextId(),
                                tab.getId(),
                                model.indexOf(tab),
                                text(tab.getTitle()),
                                url,
                                group,
                                page,
                                tab.getIsPinned(),
                                tab.getUserAgent(),
                                tab.getTabHasSensitiveContent(),
                                tab.getPageThemeColorForPersistence(),
                                tab.getLastNavigationCommittedTimestampMillis()));
            }
        }
        if (tabs.isEmpty() || tabs.size() > MAX_TABS_PER_ENTRY) {
            return TabRestoreEntryId.INVALID_TAB_RESTORE_ENTRY_ID;
        }
        if (tabs.size() == 1 && tabs.get(0).group() == null) id = tabs.get(0).sessionId();
        if (!write(new Closure(id, System.currentTimeMillis(), List.copyOf(tabs)))) {
            return TabRestoreEntryId.INVALID_TAB_RESTORE_ENTRY_ID;
        }
        prune();
        notifyObservers();
        return id;
    }

    List<Closure> closures() {
        ensureLoaded();
        List<Closure> closures = new ArrayList<>(mClosures.size());
        for (StoredClosure item : mClosures.descendingMap().values()) {
            if (!mRestoring.contains(item.closure().id())) closures.add(item.closure());
        }
        return closures;
    }

    boolean beginRestore(Closure closure) {
        var stored = mClosures.get(closure.id());
        return stored != null && stored.closure() == closure && mRestoring.add(closure.id());
    }

    void finishRestore(Closure closure, Set<Integer> restoredIds) {
        mRestoring.remove(closure.id());
        var stored = mClosures.get(closure.id());
        if (restoredIds.isEmpty() || stored == null || stored.closure() != closure) return;

        List<ClosedTab> remaining = new ArrayList<>();
        for (ClosedTab tab : closure.tabs()) {
            if (!restoredIds.contains(tab.sessionId())) remaining.add(tab);
        }
        if (remaining.isEmpty()) {
            remove(closure.id());
        } else {
            var updated = new Closure(closure.id(), closure.timestamp(), List.copyOf(remaining));
            if (!write(updated)) {
                remove(closure.id());
                mClosures.put(closure.id(), new StoredClosure(updated, stored.bytes()));
            }
        }
        notifyObservers();
    }

    void clear(int count) {
        ensureLoaded();
        int toRemove = Math.min(count, mClosures.size());
        if (toRemove <= 0) return;
        for (int i = 0; i < toRemove; i++) remove(mClosures.firstKey());
        notifyObservers();
    }

    void clearAll() {
        try (var ignored = StrictModeContext.allowDiskWrites()) {
            String[] files = mDirectory.list();
            if (files != null) {
                for (String name : files) {
                    int id = getEntryFileId(name);
                    if (id > 0) fileFor(id).delete();
                }
            }
        }
        mLoaded = true;
        if (mClosures.isEmpty()) return;
        mClosures.clear();
        notifyObservers();
    }

    void addObserver(Runnable observer) {
        mObservers.addObserver(observer);
    }

    void removeObserver(Runnable observer) {
        mObservers.removeObserver(observer);
    }

    private void notifyObservers() {
        for (Runnable observer : mObservers) observer.run();
    }

    private int nextId() {
        if (mLastId == Integer.MAX_VALUE)
            throw new IllegalStateException("Recent tab IDs exhausted");
        return ++mLastId;
    }

    private void ensureLoaded() {
        if (mLoaded) return;
        mLoaded = true;
        try (var ignored = StrictModeContext.allowDiskWrites()) {
            String[] files = mDirectory.list();
            if (files == null) return;
            var ids = new TreeSet<Integer>();
            for (String name : files) {
                if (name.endsWith(".new")) continue;
                int id = getEntryFileId(name);
                if (id > 0) ids.add(id);
            }
            long bytes = 0;
            for (int id : ids.descendingSet()) {
                AtomicFile file = fileFor(id);
                if (mClosures.size() == MAX_ENTRIES || bytes >= MAX_STORE_BYTES) {
                    file.delete();
                    continue;
                }
                try (var stream = file.openRead()) {
                    long length = stream.getChannel().size();
                    if (length > MAX_ENTRY_BYTES || length > MAX_STORE_BYTES - bytes) continue;
                    var input = new DataInputStream(new BufferedInputStream(stream));
                    var closure = readClosure(input, id);
                    if (input.read() != -1) throw new IOException("Unexpected data after entry");
                    mClosures.put(id, new StoredClosure(closure, length));
                    mLastId = Math.max(id, mLastId);
                    for (ClosedTab tab : closure.tabs())
                        mLastId = Math.max(tab.sessionId(), mLastId);
                    bytes += length;
                } catch (IOException | RuntimeException invalid) {
                    Log.w(TAG, "Could not read a recently closed entry", invalid);
                }
            }
        }
    }

    private static int getEntryFileId(String name) {
        var match = ENTRY_FILE.matcher(name);
        if (!match.matches()) return 0;
        long id = Long.parseLong(match.group(1));
        return id < Integer.MAX_VALUE ? (int) id : 0;
    }

    private void prune() {
        long bytes = 0;
        for (StoredClosure closure : mClosures.values()) bytes += closure.bytes();
        while (mClosures.size() > MAX_ENTRIES || bytes > MAX_STORE_BYTES) {
            var oldest = mClosures.firstEntry();
            bytes -= oldest.getValue().bytes();
            remove(oldest.getKey());
        }
    }

    private void remove(int id) {
        try (var ignored = StrictModeContext.allowDiskWrites()) {
            fileFor(id).delete();
        }
        mClosures.remove(id);
    }

    private AtomicFile fileFor(int id) {
        return new AtomicFile(new File(mDirectory, id + ".entry"));
    }

    private boolean write(Closure closure) {
        try (var ignored = StrictModeContext.allowDiskWrites()) {
            AtomicFile file = fileFor(closure.id());
            @Nullable FileOutputStream stream = null;
            try {
                stream = file.startWrite();
                var output = new DataOutputStream(new BufferedOutputStream(stream));
                writeClosure(output, closure);
                output.flush();
                long bytes = stream.getChannel().size();
                if (bytes > MAX_ENTRY_BYTES)
                    throw new IOException("Recently closed entry is too large");
                file.finishWrite(stream);
                mClosures.put(closure.id(), new StoredClosure(closure, bytes));
                return true;
            } catch (IOException | RuntimeException failure) {
                if (stream != null) file.failWrite(stream);
                Log.w(TAG, "Could not write a recently closed entry", failure);
                return false;
            }
        }
    }

    private static void writeClosure(DataOutputStream output, Closure closure) throws IOException {
        output.writeInt(FILE_VERSION);
        output.writeLong(closure.timestamp());
        output.writeInt(closure.tabs().size());
        for (ClosedTab tab : closure.tabs()) {
            output.writeInt(tab.sessionId());
            output.writeInt(tab.originalId());
            output.writeInt(tab.index());
            writeString(output, tab.title());
            writeString(output, tab.url().getSpec());
            output.writeBoolean(tab.group() != null);
            Group group = tab.group();
            if (group != null) {
                output.writeLong(group.id().getHigh());
                output.writeLong(group.id().getLow());
                writeString(output, group.title());
                output.writeInt(group.color());
            }
            output.writeBoolean(tab.pinned());
            output.writeInt(tab.userAgent());
            output.writeBoolean(tab.sensitive());
            output.writeInt(tab.themeColor());
            output.writeLong(tab.lastCommittedTime());
            SavedPageState page = tab.page();
            output.writeInt(page == null ? 0 : page.buffer().remaining());
            if (page != null) {
                output.writeInt(page.format());
                output.writeInt(page.version());
                ByteBuffer buffer = page.buffer().duplicate();
                byte[] chunk = new byte[Math.min(buffer.remaining(), 8192)];
                while (buffer.hasRemaining()) {
                    int size = Math.min(buffer.remaining(), chunk.length);
                    buffer.get(chunk, 0, size);
                    output.write(chunk, 0, size);
                }
            }
        }
    }

    private Closure readClosure(DataInputStream input, int id) throws IOException {
        if (input.readInt() != FILE_VERSION) throw new IOException("Unsupported entry format");
        long timestamp = input.readLong();
        int size = input.readInt();
        if (size <= 0 || size > MAX_TABS_PER_ENTRY) throw new IOException("Invalid tab count");
        List<ClosedTab> tabs = new ArrayList<>(size);
        var sessionIds = new HashSet<Integer>();
        for (int i = 0; i < size; i++) {
            int sessionId = input.readInt();
            if (sessionId <= 0 || !sessionIds.add(sessionId))
                throw new IOException("Invalid session ID");
            int originalId = input.readInt();
            int index = input.readInt();
            String title = readString(input);
            GURL url = new GURL(readString(input));
            if (!url.isValid() || url.isEmpty()) throw new IOException("Invalid URL");
            Group group =
                    input.readBoolean()
                            ? new Group(
                                    new Token(input.readLong(), input.readLong()),
                                    readString(input),
                                    input.readInt())
                            : null;
            boolean pinned = input.readBoolean();
            int userAgent = input.readInt();
            boolean sensitive = input.readBoolean();
            int themeColor = input.readInt();
            long lastCommittedTime = input.readLong();
            int bytes = input.readInt();
            if (bytes < 0 || bytes > MAX_TAB_HISTORY_BYTES)
                throw new IOException("Invalid page state size");
            @Nullable SavedPageState page = null;
            if (bytes > 0) {
                int format = input.readInt();
                int version = input.readInt();
                byte[] payload = new byte[bytes];
                input.readFully(payload);
                if (format == SavedPageStateCodec.WEBVIEW_FORMAT) {
                    page = mCodec.decode(ByteBuffer.wrap(payload), format, version);
                }
            }
            tabs.add(
                    new ClosedTab(
                            sessionId,
                            originalId,
                            index,
                            title,
                            url,
                            group,
                            page,
                            pinned,
                            userAgent,
                            sensitive,
                            themeColor,
                            lastCommittedTime));
        }
        return new Closure(id, timestamp, List.copyOf(tabs));
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_STRING_BYTES) throw new IOException("String is too large");
        output.writeInt(bytes.length);
        output.write(bytes);
    }

    private static String readString(DataInputStream input) throws IOException {
        int size = input.readInt();
        if (size < 0 || size > MAX_STRING_BYTES) throw new IOException("Invalid string size");
        byte[] bytes = new byte[size];
        input.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String text(@Nullable String value) {
        if (value == null) return "";
        return value.substring(0, Math.min(value.length(), MAX_STRING_BYTES / 4));
    }
}

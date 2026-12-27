package org.chromium.chrome.browser.tabpersistence;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;

import org.chromium.base.Callback;
import org.chromium.base.Log;
import org.chromium.base.ThreadUtils;
import org.chromium.base.Token;
import org.chromium.base.lifetime.Destroyable;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskRunner;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.tab.ScopedStorageBatch;
import org.chromium.chrome.browser.tab.StorageLoadWarningCode;
import org.chromium.chrome.browser.tab.StorageLoadedData;
import org.chromium.chrome.browser.tab.StorageLoadedData.LoadedTabState;
import org.chromium.chrome.browser.tab.StorageLoadedData.StorageLoadWarning;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabGroupCollectionData;
import org.chromium.chrome.browser.tab.TabSavedPageStateCodec;
import org.chromium.chrome.browser.tab.TabSessionStorage;
import org.chromium.chrome.browser.tab.TabState;
import org.chromium.chrome.browser.tab.TabStateExtractor;
import org.chromium.components.split_tabs.SplitTabLayout;
import org.chromium.components.split_tabs.SplitTabVisualData;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

@NullMarked
public final class LocalTabSessionStorage implements TabSessionStorage, Destroyable {
    public record Slot(int id, boolean pinned, @Nullable Token group) {}

    public record Split(int firstTabId, int secondTabId, SplitTabVisualData visualData) {}

    public record Layout(
            int activeTabId,
            List<Slot> tabs,
            List<TabGroupCollectionData> groups,
            List<Split> splits) {
        public Layout {
            tabs = List.copyOf(tabs);
            groups = List.copyOf(groups);
            splits = List.copyOf(splits);
        }
    }

    public static final class RestoredData extends StorageLoadedData {
        private final List<Split> mSplits;

        private RestoredData(
                LoadedTabState[] tabs,
                TabGroupCollectionData[] groups,
                int activeIndex,
                StorageLoadWarning[] warnings,
                List<Split> splits) {
            super(tabs, groups, activeIndex, warnings);
            mSplits = splits;
        }

        public List<Split> getSplits() {
            return mSplits;
        }
    }

    private record Model(String windowTag, boolean incognito) {
        String[] selectionArgs() {
            return new String[] {windowTag, incognito ? "1" : "0"};
        }

        String[] selectionArgs(int id) {
            return new String[] {windowTag, incognito ? "1" : "0", Integer.toString(id)};
        }
    }

    private static final String TAG = "LocalTabState";
    private static final String TABLE = "session_rows";
    private static final String MODEL_CONDITION = "window_tag = ? AND incognito = ?";
    private static final String ROW_CONDITION = MODEL_CONDITION + " AND row_id = ?";
    private static final int LAYOUT_ID = -1;
    private static final int LAYOUT_VERSION = 1;
    private static final int MAX_TAB_COUNT = 20_000;
    private static final int MAX_PAYLOAD_BYTES = 32 * 1024 * 1024;
    private static final int BLOB_CHUNK_BYTES = 512 * 1024;
    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final TaskRunner TASKS =
            PostTask.createSequencedTaskRunner(TaskTraits.USER_BLOCKING_MAY_BLOCK);

    private final File mFile;
    private final Map<String, SecretKeySpec> mKeys = new HashMap<>();
    private final TabStateSerializer mRegularSerializer =
            new FlatBufferTabStateSerializer(false, new TabSavedPageStateCodec());
    private final TabStateSerializer mPrivateSerializer =
            new FlatBufferTabStateSerializer(true, new TabSavedPageStateCodec());
    private final List<Consumer<SQLiteDatabase>> mPendingWrites = new ArrayList<>();
    private final List<Runnable> mPendingCommitCallbacks = new ArrayList<>();
    private final List<Runnable> mPendingCallbacks = new ArrayList<>();
    private @Nullable SQLiteDatabase mDatabase;
    private int mOpenBatches;
    private boolean mDestroyed;

    public LocalTabSessionStorage(File directory) {
        mFile = new File(directory, "ViumTabSessions.db");
    }

    @Override
    public void boostPriority() {}

    @Override
    public void saveTabData(Tab tab) {
        throw new IllegalArgumentException("A local tab save requires its window and model");
    }

    @Override
    public void saveTabData(String windowTag, boolean isOffTheRecord, Tab tab) {
        if (tab.isOffTheRecord() != isOffTheRecord) {
            throw new IllegalArgumentException(
                    "Tab and storage model have different privacy modes");
        }
        TabState state = TabStateExtractor.from(tab);
        if (state == null) return;
        if (state.contentsState != null) state.contentsState = state.contentsState.copyForStorage();

        var model = new Model(windowTag, isOffTheRecord);
        int id = tab.getId();
        write(
                db -> {
                    ByteBuffer bytes = serializer(model).serialize(state);
                    byte[] payload = new byte[bytes.remaining()];
                    bytes.get(payload);
                    saveRow(db, model, id, payload);
                });
    }

    public void saveLayout(
            String windowTag, boolean incognito, Layout layout, boolean prune, Runnable callback) {
        var model = new Model(windowTag, incognito);
        write(
                db -> {
                    saveRow(db, model, LAYOUT_ID, encodeLayout(layout));
                    if (!prune) return;

                    Set<Integer> retained = new HashSet<>();
                    retained.add(LAYOUT_ID);
                    for (Slot slot : layout.tabs()) retained.add(slot.id());

                    for (int id : readIds(db, model)) {
                        if (!retained.contains(id))
                            db.delete(TABLE, ROW_CONDITION, model.selectionArgs(id));
                    }
                },
                List.of(callback));
    }

    @Override
    public void loadAllData(
            String windowTag, boolean isOffTheRecord, Callback<StorageLoadedData> callback) {
        var model = new Model(windowTag, isOffTheRecord);
        read(db -> load(db, model), callback, failedLoad());
    }

    @Override
    public void countTabsForWindow(
            String windowTag, boolean isOffTheRecord, Callback<Integer> callback) {
        var model = new Model(windowTag, isOffTheRecord);
        read(db -> count(db, model), callback, 0);
    }

    @Override
    public void clearState() {
        write(db -> db.delete(TABLE, null, null));
    }

    @Override
    public void clearWindow(String windowTag) {
        write(db -> db.delete(TABLE, "window_tag = ?", new String[] {windowTag}));
    }

    public void clearMergedWindow(String windowTag, Runnable onCommitted) {
        write(
                db -> db.delete(TABLE, "window_tag = ?", new String[] {windowTag}),
                List.of(onCommitted));
    }

    @Override
    public void clearAllWindowsExcept(List<String> windowTags) {
        var retained = Set.copyOf(windowTags);
        write(
                db -> {
                    var windowsToRemove = new ArrayList<String>();
                    try (var cursor =
                            db.query(
                                    true,
                                    TABLE,
                                    new String[] {"window_tag"},
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null)) {
                        while (cursor.moveToNext()) {
                            String tag = cursor.getString(0);
                            if (!retained.contains(tag)) windowsToRemove.add(tag);
                        }
                    }
                    for (String tag : windowsToRemove) {
                        db.delete(TABLE, "window_tag = ?", new String[] {tag});
                    }
                });
    }

    @Override
    public void clearModel(String windowTag, boolean isOffTheRecord) {
        var model = new Model(windowTag, isOffTheRecord);
        write(db -> db.delete(TABLE, MODEL_CONDITION, model.selectionArgs()));
    }

    @Override
    public ScopedStorageBatch createBatch() {
        ThreadUtils.assertOnUiThread();
        if (mDestroyed) throw new IllegalStateException("Tab storage is closed");
        mOpenBatches++;
        return new ScopedStorageBatch() {
            private boolean mClosed;

            @Override
            public void close() {
                ThreadUtils.assertOnUiThread();
                if (mClosed) return;
                mClosed = true;
                if (--mOpenBatches == 0) flushBatch();
            }
        };
    }

    @Override
    public void setKey(String windowTag, byte[] key) {
        if (key.length != KEY_BYTES) throw new IllegalArgumentException("Invalid private tab key");
        var secret = new SecretKeySpec(key, "AES");
        write(db -> mKeys.put(windowTag, secret));
    }

    @Override
    public byte[] generateKey(String windowTag) {
        byte[] key = new byte[KEY_BYTES];
        RANDOM.nextBytes(key);
        setKey(windowTag, key);
        return key;
    }

    @Override
    public void removeKey(String windowTag) {
        var model = new Model(windowTag, true);
        write(
                db -> {
                    db.delete(TABLE, MODEL_CONDITION, model.selectionArgs());
                    mKeys.remove(windowTag);
                });
    }

    @Override
    public void destroy() {
        ThreadUtils.assertOnUiThread();
        if (mDestroyed) return;
        mDestroyed = true;
        flushBatch();
        TASKS.execute(
                () -> {
                    mKeys.clear();
                    if (mDatabase != null) mDatabase.close();
                    mDatabase = null;
                });
    }

    private SQLiteDatabase database() {
        if (mDatabase != null) return mDatabase;
        File directory = mFile.getParentFile();
        if (directory == null
                || (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())) {
            throw new SQLiteException("Could not create the tab session directory");
        }
        SQLiteDatabase database = SQLiteDatabase.openOrCreateDatabase(mFile, null);
        try {
            database.execSQL(
                    "CREATE TABLE IF NOT EXISTS session_rows (window_tag TEXT NOT NULL, incognito"
                            + " INTEGER NOT NULL, row_id INTEGER NOT NULL, payload BLOB NOT NULL,"
                            + " PRIMARY KEY (window_tag, incognito, row_id)) WITHOUT ROWID");
        } catch (RuntimeException failure) {
            database.close();
            throw failure;
        }
        mDatabase = database;
        return database;
    }

    private void write(Consumer<SQLiteDatabase> operation) {
        write(operation, List.of());
    }

    private void write(Consumer<SQLiteDatabase> operation, List<Runnable> commitCallbacks) {
        ThreadUtils.assertOnUiThread();
        if (mDestroyed) return;
        if (mOpenBatches > 0) {
            mPendingWrites.add(operation);
            mPendingCommitCallbacks.addAll(commitCallbacks);
        } else {
            postWrites(List.of(operation), commitCallbacks);
        }
    }

    private void afterBatch(Runnable operation) {
        ThreadUtils.assertOnUiThread();
        if (mOpenBatches > 0) mPendingCallbacks.add(operation);
        else TASKS.execute(operation);
    }

    private void flushBatch() {
        if (!mPendingWrites.isEmpty()) {
            postWrites(List.copyOf(mPendingWrites), List.copyOf(mPendingCommitCallbacks));
            mPendingWrites.clear();
            mPendingCommitCallbacks.clear();
        }
        for (Runnable callback : mPendingCallbacks) TASKS.execute(callback);
        mPendingCallbacks.clear();
    }

    private void postWrites(List<Consumer<SQLiteDatabase>> writes, List<Runnable> onCommitted) {
        TASKS.execute(
                () -> {
                    var previousKeys = new HashMap<>(mKeys);
                    try {
                        SQLiteDatabase db = database();
                        db.beginTransaction();
                        try {
                            for (var operation : writes) operation.accept(db);
                            db.setTransactionSuccessful();
                        } finally {
                            db.endTransaction();
                        }
                        for (Runnable callback : onCommitted) {
                            PostTask.postTask(TaskTraits.UI_DEFAULT, callback);
                        }
                    } catch (SQLiteException | IllegalArgumentException failure) {
                        mKeys.clear();
                        mKeys.putAll(previousKeys);
                        Log.e(TAG, "Could not commit tab session data", failure);
                    }
                });
    }

    private <T> void read(Function<SQLiteDatabase, T> query, Callback<T> callback, T fallback) {
        ThreadUtils.assertOnUiThread();
        if (mDestroyed) {
            PostTask.postTask(TaskTraits.UI_DEFAULT, callback.bind(fallback));
            return;
        }
        afterBatch(
                () -> {
                    T value = fallback;
                    try {
                        value = query.apply(database());
                    } catch (SQLiteException failure) {
                        Log.e(TAG, "Could not read tab session data", failure);
                    }
                    PostTask.postTask(TaskTraits.UI_DEFAULT, callback.bind(value));
                });
    }

    private TabStateSerializer serializer(Model model) {
        return model.incognito() ? mPrivateSerializer : mRegularSerializer;
    }

    private int count(SQLiteDatabase db, Model model) {
        if (model.incognito() && !mKeys.containsKey(model.windowTag())) return 0;
        try {
            byte[] encoded = loadRow(db, model, LAYOUT_ID);
            if (encoded == null) return 0;
            var storedIds = new HashSet<>(readIds(db, model));
            int count = 0;
            for (Slot slot : decodeLayout(encoded).tabs()) {
                if (storedIds.contains(slot.id())) count++;
            }
            return count;
        } catch (IOException failure) {
            Log.e(TAG, "Could not count stored tabs", failure);
            return 0;
        }
    }

    private void saveRow(SQLiteDatabase db, Model model, int id, byte[] payload) {
        if (model.incognito()) {
            SecretKeySpec key = mKeys.get(model.windowTag());
            if (key == null) throw new IllegalArgumentException("Private tab key is unavailable");
            payload = seal(model, id, key, payload);
        }
        if (payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Tab session row exceeds the storage limit");
        }
        var values = new ContentValues();
        values.put("window_tag", model.windowTag());
        values.put("incognito", model.incognito());
        values.put("row_id", id);
        values.put("payload", payload);
        db.replaceOrThrow(TABLE, null, values);
    }

    private static List<Integer> readIds(SQLiteDatabase db, Model model) {
        var ids = new ArrayList<Integer>();
        try (var cursor =
                db.query(
                        TABLE,
                        new String[] {"row_id"},
                        MODEL_CONDITION,
                        model.selectionArgs(),
                        null,
                        null,
                        "row_id")) {
            while (cursor.moveToNext()) ids.add(cursor.getInt(0));
        }
        return ids;
    }

    private byte @Nullable [] loadRow(SQLiteDatabase db, Model model, int id) throws IOException {
        String[] args = model.selectionArgs(id);
        int length;
        try (var cursor =
                db.query(
                        TABLE,
                        new String[] {"length(payload)"},
                        ROW_CONDITION,
                        args,
                        null,
                        null,
                        null)) {
            if (!cursor.moveToFirst()) return null;
            length = cursor.getInt(0);
        }
        if (length <= 0 || length > MAX_PAYLOAD_BYTES) throw new IOException("Invalid row size");

        byte[] payload = new byte[length];
        for (int offset = 0; offset < length; offset += BLOB_CHUNK_BYTES) {
            String part = "substr(payload," + (offset + 1) + "," + BLOB_CHUNK_BYTES + ")";
            try (var cursor =
                    db.query(TABLE, new String[] {part}, ROW_CONDITION, args, null, null, null)) {
                if (!cursor.moveToFirst()) throw new IOException("Missing row payload");
                byte[] chunk = cursor.getBlob(0);
                if (chunk.length != Math.min(length - offset, BLOB_CHUNK_BYTES)) {
                    throw new IOException("Invalid row payload");
                }
                System.arraycopy(chunk, 0, payload, offset, chunk.length);
            }
        }
        if (!model.incognito()) return payload;
        SecretKeySpec key = mKeys.get(model.windowTag());
        if (key == null) return null;
        return open(model, id, key, payload);
    }

    private StorageLoadedData load(SQLiteDatabase db, Model model) {
        if (model.incognito() && !mKeys.containsKey(model.windowTag())) {
            return readIds(db, model).isEmpty() ? emptyLoad() : failedLoad();
        }
        Layout layout;
        try {
            byte[] encoded = loadRow(db, model, LAYOUT_ID);
            if (encoded == null) return emptyLoad();
            layout = decodeLayout(encoded);
        } catch (IOException failure) {
            Log.e(TAG, "Could not read tab session layout", failure);
            return failedLoad();
        }

        var tabs = new ArrayList<LoadedTabState>();
        var warnings = new ArrayList<StorageLoadWarning>();
        int selectedIndex = -1;
        for (Slot slot : layout.tabs()) {
            try {
                byte[] encoded = loadRow(db, model, slot.id());
                if (encoded == null) continue;
                var state = serializer(model).deserialize(ByteBuffer.wrap(encoded));
                if (state == null) throw new IOException("Invalid tab state");
                state.isPinned = slot.pinned();
                state.tabGroupId = slot.group();
                if (slot.id() == layout.activeTabId()) selectedIndex = tabs.size();
                tabs.add(new LoadedTabState(slot.id(), state));
            } catch (IOException failure) {
                warnings.add(
                        new StorageLoadWarning(
                                StorageLoadWarningCode.PARSE_ERROR, "Could not read a stored tab"));
            }
        }
        return new RestoredData(
                tabs.toArray(LoadedTabState[]::new),
                layout.groups().toArray(TabGroupCollectionData[]::new),
                selectedIndex,
                warnings.toArray(StorageLoadWarning[]::new),
                layout.splits());
    }

    private static StorageLoadedData emptyLoad() {
        return new StorageLoadedData(
                new LoadedTabState[0],
                new TabGroupCollectionData[0],
                -1,
                new StorageLoadWarning[0]);
    }

    private static StorageLoadedData failedLoad() {
        return new StorageLoadedData(
                new LoadedTabState[0],
                new TabGroupCollectionData[0],
                -1,
                new StorageLoadWarning[] {
                    new StorageLoadWarning(
                            StorageLoadWarningCode.PARSE_ERROR, "Could not load the tab session")
                });
    }

    private static byte[] encodeLayout(Layout layout) {
        try (var bytes = new ByteArrayOutputStream();
                var output = new DataOutputStream(bytes)) {
            output.writeInt(LAYOUT_VERSION);
            output.writeInt(layout.activeTabId());
            output.writeInt(layout.tabs().size());
            for (Slot slot : layout.tabs()) {
                output.writeInt(slot.id());
                output.writeBoolean(slot.pinned());
                output.writeBoolean(slot.group() != null);
                if (slot.group() != null) writeToken(output, slot.group());
            }
            output.writeInt(layout.groups().size());
            for (TabGroupCollectionData group : layout.groups()) {
                writeToken(output, group.getTabGroupId());
                output.writeUTF(group.getTitle());
                output.writeInt(group.getColor());
                output.writeBoolean(group.isCollapsed());
            }
            output.writeInt(layout.splits().size());
            for (Split split : layout.splits()) {
                output.writeInt(split.firstTabId());
                output.writeInt(split.secondTabId());
                output.writeInt(split.visualData().getSplitLayout());
                output.writeDouble(split.visualData().getSplitRatio());
            }
            output.flush();
            return bytes.toByteArray();
        } catch (IOException failure) {
            throw new IllegalArgumentException("Could not encode tab layout", failure);
        }
    }

    private static Layout decodeLayout(byte[] bytes) throws IOException {
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (input.readInt() != LAYOUT_VERSION) throw new IOException("Unknown layout format");
            int activeTabId = input.readInt();
            var tabs = new ArrayList<Slot>();
            var ids = new LinkedHashSet<Integer>();
            int tabCount = readCount(input);
            for (int i = 0; i < tabCount; i++) {
                int id = input.readInt();
                if (id < 0 || !ids.add(id)) throw new IOException("Invalid tab ID in layout");
                boolean pinned = input.readBoolean();
                Token group = input.readBoolean() ? readToken(input) : null;
                tabs.add(new Slot(id, pinned, group));
            }
            var groups = new ArrayList<TabGroupCollectionData>();
            int groupCount = readCount(input);
            for (int i = 0; i < groupCount; i++) {
                groups.add(
                        new TabGroupCollectionData(
                                readToken(input),
                                input.readUTF(),
                                input.readInt(),
                                input.readBoolean()));
            }
            var splits = new ArrayList<Split>();
            int splitCount = readCount(input);
            for (int i = 0; i < splitCount; i++) {
                int firstId = input.readInt();
                int secondId = input.readInt();
                int orientation = input.readInt();
                double ratio = input.readDouble();
                if (firstId == secondId
                        || !ids.contains(firstId)
                        || !ids.contains(secondId)
                        || !(ratio >= 0 && ratio <= 1)
                        || (orientation != SplitTabLayout.SIDE_BY_SIDE
                                && orientation != SplitTabLayout.STACKED)) {
                    throw new IOException("Invalid split view");
                }
                splits.add(
                        new Split(firstId, secondId, new SplitTabVisualData(orientation, ratio)));
            }
            if (input.read() != -1) throw new IOException("Unexpected data after layout");
            return new Layout(activeTabId, tabs, groups, splits);
        }
    }

    private static int readCount(DataInputStream input) throws IOException {
        int count = input.readInt();
        if (count < 0 || count > MAX_TAB_COUNT) throw new IOException("Invalid layout size");
        return count;
    }

    private static Token readToken(DataInputStream input) throws IOException {
        return new Token(input.readLong(), input.readLong());
    }

    private static void writeToken(DataOutputStream output, Token token) throws IOException {
        output.writeLong(token.getHigh());
        output.writeLong(token.getLow());
    }

    private static byte[] seal(Model model, int id, SecretKeySpec key, byte[] payload) {
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, model, id, key, nonce).doFinal(payload);
            return ByteBuffer.allocate(nonce.length + encrypted.length)
                    .put(nonce)
                    .put(encrypted)
                    .array();
        } catch (GeneralSecurityException failure) {
            throw new IllegalArgumentException("Could not encrypt private tab state", failure);
        }
    }

    private static byte[] open(Model model, int id, SecretKeySpec key, byte[] sealed)
            throws IOException {
        if (sealed.length < NONCE_BYTES + TAG_BITS / Byte.SIZE) {
            throw new IOException("Invalid encrypted tab state");
        }
        try {
            byte[] nonce = Arrays.copyOf(sealed, NONCE_BYTES);
            return cipher(Cipher.DECRYPT_MODE, model, id, key, nonce)
                    .doFinal(sealed, NONCE_BYTES, sealed.length - NONCE_BYTES);
        } catch (GeneralSecurityException failure) {
            throw new IOException("Could not authenticate private tab state", failure);
        }
    }

    private static Cipher cipher(int mode, Model model, int id, SecretKeySpec key, byte[] nonce)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(ByteBuffer.allocate(Integer.BYTES).putInt(id).array());
        cipher.updateAAD(model.windowTag().getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}

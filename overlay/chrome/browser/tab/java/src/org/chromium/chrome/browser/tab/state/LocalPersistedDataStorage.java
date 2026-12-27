package org.chromium.chrome.browser.tab.state;

import static org.chromium.build.NullUtil.assertNonNull;

import android.util.AtomicFile;

import org.chromium.base.Callback;
import org.chromium.base.Log;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskRunner;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.profiles.ProfileManager;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

@NullMarked
final class LocalPersistedDataStorage implements PersistedDataStorage {
    private static final String TAG = "LocalTabMetadata";
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{1,120}");
    private static final Pattern FILE_NAME =
            Pattern.compile("([A-Za-z0-9_-]{1,120})\\.data(?:\\.bak|\\.new)?");
    private static final TaskRunner sTasks =
            PostTask.createSequencedTaskRunner(TaskTraits.USER_VISIBLE_MAY_BLOCK);

    private final @Nullable File mDirectory;
    private final Map<String, byte[]> mMemory = new HashMap<>();
    private boolean mDestroyed;

    LocalPersistedDataStorage(Profile profile) {
        mDirectory =
                profile.isOffTheRecord()
                        ? null
                        : new File(
                                assertNonNull(
                                        ProfileManager.getLocalOriginalProfileDirectory(profile)),
                                "tab-metadata");
    }

    @Override
    public void save(String key, byte @Nullable [] data) {
        if (mDestroyed) return;
        if (data == null) {
            delete(key);
            return;
        }
        checkKey(key);
        byte[] snapshot = data.clone();
        sTasks.execute(
                () -> {
                    if (mDirectory == null) {
                        mMemory.put(key, snapshot);
                    } else {
                        write(file(mDirectory, key), snapshot);
                    }
                });
    }

    @Override
    public void load(String key, Callback<byte @Nullable []> callback) {
        checkKey(key);
        if (mDestroyed) {
            PostTask.postTask(TaskTraits.UI_DEFAULT, callback.bind(null));
            return;
        }
        sTasks.execute(
                () -> {
                    byte[] data =
                            mDirectory == null ? mMemory.get(key) : read(file(mDirectory, key));
                    byte[] result = mDirectory == null && data != null ? data.clone() : data;
                    PostTask.postTask(
                            TaskTraits.UI_DEFAULT,
                            () -> callback.onResult(mDestroyed ? null : result));
                });
    }

    @Override
    public void delete(String key) {
        if (mDestroyed) return;
        checkKey(key);
        sTasks.execute(
                () -> {
                    if (mDirectory == null) {
                        mMemory.remove(key);
                    } else {
                        file(mDirectory, key).delete();
                    }
                });
    }

    @Override
    public void performMaintenance(String[] keysToKeep, String dataId) {
        var retained = new HashSet<>(Arrays.asList(keysToKeep));
        removeMatching(key -> key.contains(dataId) && !retained.contains(key));
    }

    void deleteByPrefix(String prefix) {
        removeMatching(key -> key.startsWith(prefix));
    }

    private void removeMatching(Predicate<String> shouldRemove) {
        if (mDestroyed) return;
        sTasks.execute(
                () -> {
                    if (mDirectory == null) {
                        mMemory.keySet().removeIf(shouldRemove);
                        return;
                    }
                    String[] entries = mDirectory.list();
                    if (entries == null) return;
                    for (String entry : entries) {
                        var matcher = FILE_NAME.matcher(entry);
                        if (!matcher.matches()) continue;
                        String key = assertNonNull(matcher.group(1));
                        if (shouldRemove.test(key)) file(mDirectory, key).delete();
                    }
                });
    }

    @Override
    public void destroy() {
        mDestroyed = true;
        if (mDirectory == null) sTasks.execute(mMemory::clear);
    }

    private static void checkKey(String key) {
        if (!KEY.matcher(key).matches()) throw new IllegalArgumentException("Invalid tab data key");
    }

    private static AtomicFile file(File directory, String key) {
        return new AtomicFile(new File(directory, key + ".data"));
    }

    private static void write(AtomicFile file, byte[] data) {
        FileOutputStream output = null;
        try {
            output = file.startWrite();
            output.write(data);
            file.finishWrite(output);
        } catch (IOException error) {
            file.failWrite(output);
            Log.w(TAG, "Could not save tab metadata", error);
        }
    }

    private static byte @Nullable [] read(AtomicFile file) {
        try {
            return file.readFully();
        } catch (FileNotFoundException ignored) {
            return null;
        } catch (IOException error) {
            Log.w(TAG, "Could not read tab metadata", error);
            return null;
        }
    }
}

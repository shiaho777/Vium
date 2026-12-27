package org.chromium.chrome.browser.share;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;
import org.json.JSONArray;
import org.json.JSONException;

import org.chromium.base.Callback;
import org.chromium.base.ContextUtils;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.SequencedTaskRunner;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

@JNINamespace("sharing")
@NullMarked
public final class LocalShareTargetsStore {
    private static final String HISTORY_PREFIX = "usage:";
    private static final String RANKING_PREFIX = "rank:";
    private static final long DAY_MILLIS = TimeUnit.DAYS.toMillis(1);
    private static final long HISTORY_DAYS = 90;
    private static final long RECENT_DAYS = 7;
    private static final SequencedTaskRunner STORAGE =
            PostTask.createSequencedTaskRunner(TaskTraits.USER_VISIBLE_MAY_BLOCK);

    private record HistoryKey(long day, String target) {}

    private LocalShareTargetsStore() {}

    static void add(String profile, String target) {
        STORAGE.execute(() -> {
            var preferences = preferences(profile);
            Map<String, ?> entries = preferences.getAll();
            long today = day(System.currentTimeMillis());
            String key = HISTORY_PREFIX + today + ":" + target;
            int count = entries.get(key) instanceof Integer value ? Math.max(0, value) : 0;
            var editor = preferences.edit().putInt(key, count == Integer.MAX_VALUE ? count : count + 1);
            for (String existing : entries.keySet()) {
                HistoryKey entry = parseHistoryKey(existing);
                if (entry != null && entry.day() <= today - HISTORY_DAYS) editor.remove(existing);
            }
            editor.apply();
        });
    }

    static void rank(String profile, String type, List<String> available, int fold, int length,
            boolean persist, Callback<List<String>> callback) {
        if (length <= 0) {
            PostTask.postTask(TaskTraits.UI_DEFAULT, () -> callback.onResult(List.of()));
            return;
        }
        List<String> candidates = List.copyOf(available);
        STORAGE.execute(() -> {
            var preferences = preferences(profile);
            var all = new TreeMap<String, Integer>();
            var recent = new TreeMap<String, Integer>();
            long today = day(System.currentTimeMillis());
            Map<String, ?> entries = preferences.getAll();
            for (Map.Entry<String, ?> value : entries.entrySet()) {
                HistoryKey entry = parseHistoryKey(value.getKey());
                if (entry == null || !(value.getValue() instanceof Integer count) || count <= 0
                        || entry.day() <= today - HISTORY_DAYS) continue;
                all.merge(entry.target(), count, LocalShareTargetsStore::addCounts);
                if (entry.day() >= today - RECENT_DAYS) {
                    recent.merge(entry.target(), count, LocalShareTargetsStore::addCounts);
                }
            }
            List<String> names = new ArrayList<>(all.keySet());
            int[] totals = new int[names.size()];
            int[] recentTotals = new int[names.size()];
            for (int index = 0; index < names.size(); index++) {
                String name = names.get(index);
                totals[index] = all.getOrDefault(name, 0);
                recentTotals[index] = recent.getOrDefault(name, 0);
            }
            List<String> previous = readRanking(entries.get(RANKING_PREFIX + type));
            List<String> result = Arrays.asList(LocalShareTargetsStoreJni.get().rank(
                    type, candidates, previous, names, totals, recentTotals, fold, length));
            if (persist) {
                preferences.edit().putString(RANKING_PREFIX + type,
                        new JSONArray(result.subList(length, result.size())).toString()).apply();
            }
            List<String> visible = List.copyOf(result.subList(0, length));
            PostTask.postTask(TaskTraits.UI_DEFAULT, callback.bind(visible));
        });
    }

    public static void clear(
            String profile, long beginMillis, long endMillis, Callback<Boolean> onComplete) {
        STORAGE.execute(() -> {
            var preferences = preferences(profile);
            boolean success = true;
            if (endMillis > beginMillis) {
                var editor = preferences.edit();
                long firstDay = day(beginMillis);
                long lastDay = day(endMillis - 1);
                for (String key : preferences.getAll().keySet()) {
                    HistoryKey entry = parseHistoryKey(key);
                    if (key.startsWith(RANKING_PREFIX)
                            || (entry != null && entry.day() >= firstDay && entry.day() <= lastDay)) {
                        editor.remove(key);
                    }
                }
                success = editor.commit();
            }
            boolean committed = success;
            PostTask.postTask(TaskTraits.UI_DEFAULT, onComplete.bind(committed));
        });
    }

    private static SharedPreferences preferences(String profile) {
        String name = Base64.encodeToString(profile.getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
        return ContextUtils.getApplicationContext().getSharedPreferences(
                "vium_share_targets_" + name, Context.MODE_PRIVATE);
    }

    private static List<String> readRanking(@Nullable Object value) {
        if (!(value instanceof String json)) return List.of();
        try {
            JSONArray array = new JSONArray(json);
            List<String> ranking = new ArrayList<>(array.length());
            for (int index = 0; index < array.length(); index++) ranking.add(array.getString(index));
            return ranking;
        } catch (JSONException error) {
            return List.of();
        }
    }

    private static @Nullable HistoryKey parseHistoryKey(String key) {
        if (!key.startsWith(HISTORY_PREFIX)) return null;
        int separator = key.indexOf(':', HISTORY_PREFIX.length());
        if (separator < 0 || separator == key.length() - 1) return null;
        try {
            return new HistoryKey(Long.parseLong(key.substring(HISTORY_PREFIX.length(), separator)),
                    key.substring(separator + 1));
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private static long day(long millis) {
        return Math.floorDiv(millis, DAY_MILLIS);
    }

    private static int addCounts(int first, int second) {
        return (int) Math.min(Integer.MAX_VALUE, (long) first + second);
    }

    @NativeMethods
    interface Natives {
        @JniType("std::vector<std::string>")
        String[] rank(@JniType("std::string") String type,
                @JniType("std::vector<std::string>") List<String> available,
                @JniType("std::vector<std::string>") List<String> previous,
                @JniType("std::vector<std::string>") List<String> historyTargets,
                @JniType("std::vector<int32_t>") int[] totals,
                @JniType("std::vector<int32_t>") int[] recentTotals,
                int fold, int length);
    }
}

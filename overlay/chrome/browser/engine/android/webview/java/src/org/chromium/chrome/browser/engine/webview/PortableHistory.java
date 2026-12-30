package org.chromium.chrome.browser.engine.webview;

import android.os.Bundle;

import org.chromium.chrome.browser.engine.PageHistory;
import org.json.JSONArray;
import org.json.JSONException;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.function.Predicate;

final class PortableHistory {
    private static final String URLS = "vium.urls";
    private static final String OFFSETS = "vium.offsets";
    private static final String IMPORTED = "vium.imported";
    private static final int LIMIT = 200;
    private final ArrayList<String> urls = new ArrayList<>();
    private final ArrayList<Integer> offsets = new ArrayList<>();
    private int current;
    private int target = -1;
    private int nativeIndex = -1;
    private final java.util.Map<Integer,Integer> nativeEntries = new java.util.HashMap<>();

    static PortableHistory read(WebViewPageStateCodec.PageState page,Predicate<String> allowed) {
        Bundle bundle = page.historyBundle();
        boolean plugin = EngineRegistry.isPluginPackage(page.provider);
        byte[] raw = bundle.getByteArray(plugin ? "urls" : URLS);
        if (raw == null || page.url == null) return null;
        try {
            var list = new JSONArray(new String(raw,StandardCharsets.UTF_8));
            var result = new PortableHistory();
            result.current = list.getInt(0);
            int count = list.length() - 1;
            if (count > LIMIT || result.current < 0 || result.current >= count) return null;
            byte[] positions = bundle.getByteArray(plugin ? "offsets" : OFFSETS);
            ByteBuffer values = positions != null && positions.length == count * 4
                    ? ByteBuffer.wrap(positions) : null;
            for (int i = 0; i < count; ++i) {
                String url = list.getString(i + 1);
                if (!allowed.test(url)) return null;
                result.urls.add(url);
                result.offsets.add(values == null ? 0 : Math.max(0,values.getInt()));
            }
            if (!page.url.equals(result.urls.get(result.current))) return null;
            return result;
        } catch (JSONException invalid) {
            return null;
        }
    }

    static Bundle nativeBundle(WebViewPageStateCodec.PageState page) {
        Bundle bundle = page.historyBundle();
        bundle.remove(URLS);
        bundle.remove(OFFSETS);
        bundle.remove(IMPORTED);
        return bundle;
    }

    static boolean imported(Bundle bundle) { return bundle.containsKey(IMPORTED); }

    static void write(Bundle bundle,PageHistory history,int scroll,PortableHistory imported,float density) {
        int index = history.currentIndex();
        int size = history.urls().size();
        if (index < 0 || index >= size) return;
        int start = Math.max(0,Math.min(index - LIMIT / 2,size - LIMIT));
        int end = Math.min(size,start + LIMIT);
        var list = new JSONArray().put(index - start);
        var values = ByteBuffer.allocate((end - start) * 4);
        for (int i = start; i < end; ++i) {
            list.put(history.urls().get(i));
            int offset = i == index ? Math.round(scroll / density)
                    : imported == null ? 0 : imported.offset(i);
            values.putInt(offset);
        }
        byte[] raw = list.toString().getBytes(StandardCharsets.UTF_8);
        if (raw.length > 1024 * 1024 || bundle.size() > 13) return;
        bundle.putByteArray(URLS,raw);
        bundle.putByteArray(OFFSETS,values.array());
        if (imported != null) bundle.putByteArray(IMPORTED,new byte[]{1});
    }

    PageHistory snapshot() { return new PageHistory(current,urls); }
    int index() { return current; }
    int offset(int index) { return offsets.get(index); }
    boolean canMove(int index) { return index >= 0 && index < urls.size() && index != current; }

    String select(int index,int scroll) {
        offsets.set(current,Math.max(0,scroll));
        target = index;
        return urls.get(index);
    }

    void restored(int index) {
        nativeIndex = index;
        if (index >= 0) nativeEntries.put(current,index);
    }

    int nativeEntry(int index) { return nativeEntries.getOrDefault(index,-1); }
    boolean traversing() { return target >= 0; }
    void cancel() { target = -1; }

    void commit(String url,int index) {
        if (target >= 0) {
            current = target;
            target = -1;
        } else if (index != nativeIndex || nativeIndex < 0) {
            for (var entry : nativeEntries.entrySet()) {
                if (entry.getValue() == index && urls.get(entry.getKey()).equals(url)) {
                    current = entry.getKey();
                    nativeIndex = index;
                    return;
                }
            }
            nativeEntries.keySet().removeIf(key -> key > current);
            urls.subList(current + 1,urls.size()).clear();
            offsets.subList(current + 1,offsets.size()).clear();
            urls.add(url);
            offsets.add(0);
            if (urls.size() > LIMIT) {
                nativeEntries.clear();
                urls.remove(0);
                offsets.subList(0,1).clear();
            }
            current = urls.size() - 1;
        }
        if (!url.equals(urls.get(current))) offsets.set(current,0);
        urls.set(current,url);
        nativeEntries.values().removeIf(value -> value == index);
        restored(index);
    }
}

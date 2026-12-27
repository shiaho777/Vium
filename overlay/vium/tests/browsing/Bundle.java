package android.os;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public final class Bundle {
    private final Map<String, byte[]> mData = new HashMap<>();
    public int size() { return mData.size(); }
    public Set<String> keySet() { return mData.keySet(); }
    public void putByteArray(String key, byte[] value) { mData.put(key, value); }
    public byte[] getByteArray(String key) { return mData.get(key); }
}

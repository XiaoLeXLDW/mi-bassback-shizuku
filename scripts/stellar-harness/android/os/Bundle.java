package android.os;

import java.util.HashMap;
import java.util.Map;

public class Bundle {
    private final Map<String,Object> data = new HashMap<>();
    public Bundle() { }
    public Bundle(Bundle other) { data.putAll(other.data); }
    public void putString(String key, String value) { data.put(key, value); }
    public void putBoolean(String key, boolean value) { data.put(key, value); }
    public void putLong(String key, long value) { data.put(key, value); }
    public void putInt(String key, int value) { data.put(key, value); }
    public void putStringArray(String key, String[] value) { data.put(key, value); }
    public String getString(String key) { return (String) data.get(key); }
    public boolean getBoolean(String key, boolean fallback) { return (boolean) data.getOrDefault(key, fallback); }
    public String[] getStringArray(String key) { return (String[]) data.get(key); }
    public int getInt(String key) { return (int) data.get(key); }
}

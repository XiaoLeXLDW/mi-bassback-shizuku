package android.content;

import java.util.Set;

public interface SharedPreferences {
    boolean contains(String key);
    String getString(String key, String fallback);
    Set<String> getStringSet(String key, Set<String> fallback);
    boolean getBoolean(String key, boolean fallback);
    Editor edit();
    interface Editor {
        Editor putString(String key, String value);
        Editor putStringSet(String key, Set<String> value);
        Editor putBoolean(String key, boolean value);
        void apply();
    }
}

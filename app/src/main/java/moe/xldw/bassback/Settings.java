package moe.xldw.bassback;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** The two lists live together but are always saved independently of the active mode. */
public final class Settings {
    private static final String FILE = "relay_settings";
    private static final String XHS = "com.xingin.xhs";
    private static final Pattern PACKAGE_NAME =
            Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");

    public final String backend;
    public final String mode;
    public final Set<String> selected;
    public final Set<String> excluded;
    public final boolean speakerOnly;

    public Settings(String backend, String mode, Set<String> selected, Set<String> excluded,
            boolean speakerOnly) {
        this.backend = "STELLAR".equals(backend) || "SHIZUKU".equals(backend) ? backend : "AUTO";
        this.mode = "GLOBAL_UNSPATIALIZED".equals(mode) ? mode : "SELECTED_APPS";
        this.selected = packages(selected);
        this.excluded = packages(excluded);
        this.speakerOnly = speakerOnly;
    }

    private static Set<String> packages(Set<String> source) {
        Set<String> result = new LinkedHashSet<>();
        if (source != null) {
            for (String name : source) {
                if (name != null && name.length() <= 255 && !BuildConfig.APPLICATION_ID.equals(name)
                        && !"com.android.shell".equals(name) && PACKAGE_NAME.matcher(name).matches()) {
                    result.add(name);
                }
            }
        }
        return Collections.unmodifiableSet(result);
    }

    static synchronized Settings load(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        boolean first = !prefs.contains("selected");
        boolean installed = first && context.getPackageManager().getLaunchIntentForPackage(XHS) != null;
        Settings settings = read(prefs, installed);
        if (first) settings.write(prefs);
        return settings;
    }

    static Settings read(SharedPreferences prefs, boolean xhsInstalled) {
        Set<String> defaults = xhsInstalled ? Collections.singleton(XHS) : Collections.emptySet();
        return new Settings(prefs.getString("backend", "AUTO"),
                prefs.getString("mode", "SELECTED_APPS"),
                prefs.getStringSet("selected", defaults),
                prefs.getStringSet("excluded", Collections.emptySet()),
                prefs.getBoolean("speakerOnly", true));
    }

    void save(Context context) {
        write(context.getSharedPreferences(FILE, Context.MODE_PRIVATE));
    }

    void write(SharedPreferences prefs) {
        prefs.edit().putString("backend", backend).putString("mode", mode)
                .putStringSet("selected", selected).putStringSet("excluded", excluded)
                .putBoolean("speakerOnly", speakerOnly).apply();
    }

    Bundle toBundle() {
        Bundle result = new Bundle();
        result.putString("backend", backend);
        result.putString("mode", mode);
        result.putStringArray("selected", selected.toArray(new String[0]));
        result.putStringArray("excluded", excluded.toArray(new String[0]));
        result.putBoolean("speakerOnly", speakerOnly);
        return result;
    }

    static Settings fromBundle(Bundle input) {
        if (input == null || input.getStringArray("selected") == null
                || input.getStringArray("excluded") == null) {
            throw new IllegalArgumentException("E_CONFIG incomplete app lists");
        }
        return new Settings(input.getString("backend"), input.getString("mode"),
                new LinkedHashSet<>(Arrays.asList(input.getStringArray("selected"))),
                new LinkedHashSet<>(Arrays.asList(input.getStringArray("excluded"))),
                input.getBoolean("speakerOnly", true));
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof Settings that)) return false;
        return backend.equals(that.backend) && mode.equals(that.mode) && selected.equals(that.selected)
                && excluded.equals(that.excluded) && speakerOnly == that.speakerOnly;
    }

    @Override public int hashCode() {
        return Objects.hash(backend, mode, selected, excluded, speakerOnly);
    }
}

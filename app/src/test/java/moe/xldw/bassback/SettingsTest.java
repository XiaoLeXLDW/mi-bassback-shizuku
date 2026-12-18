package moe.xldw.bassback;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public final class SettingsTest {
    private final Map<String, Object> disk = new HashMap<>();

    // Only Editor.apply makes staged writes visible. Recreate the preferences proxy on read.
    private SharedPreferences store() {
        return (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                    if (method.getName().startsWith("get")) return disk.getOrDefault(args[0], args[1]);
                    if (!method.getName().equals("edit")) throw new AssertionError(method);
                    Map<String, Object> staged = new HashMap<>();
                    return Proxy.newProxyInstance(getClass().getClassLoader(),
                            new Class<?>[]{SharedPreferences.Editor.class}, (editor, op, value) -> {
                                if (op.getName().equals("apply")) {
                                    disk.putAll(staged);
                                    return null;
                                }
                                if (!op.getName().startsWith("put")) throw new AssertionError(op);
                                staged.put((String) value[0], value[1]);
                                return editor;
                            });
                });
    }

    @Test public void firstLaunchOnlyPreselectsInstalledXhs() {
        Settings defaults = Settings.read(store(), false);
        assertTrue(defaults.selected.isEmpty());
        assertTrue(defaults.excluded.isEmpty());
        assertTrue(defaults.speakerOnly);
        assertEquals("AUTO", defaults.backend);
        assertEquals("SELECTED_APPS", defaults.mode);
        assertEquals(Set.of("com.xingin.xhs"), Settings.read(store(), true).selected);
    }

    @Test public void explicitEmptySelectionSurvivesRelaunch() {
        Settings.read(store(), false).write(store());
        assertTrue(Settings.read(store(), true).selected.isEmpty());
    }

    @Test public void switchingScopeAndBackendPreservesBothLists() {
        Settings first = new Settings("STELLAR", "SELECTED_APPS", Set.of("com.a.video"),
                Set.of("com.b.game"), true);
        first.write(store());
        Settings restored = Settings.read(store(), false);
        assertEquals(first, restored);
        Settings global = new Settings("SHIZUKU", "GLOBAL_UNSPATIALIZED", restored.selected,
                Set.of("com.b.game", "com.c.game"), false);
        global.write(store());
        Settings reopened = Settings.read(store(), false);
        assertEquals(global, reopened);
        assertEquals(first.selected, reopened.selected);
        assertEquals(2, reopened.excluded.size());
        assertFalse(reopened.speakerOnly);
    }

    @Test public void invalidModeDoesNotBroadenScope() {
        disk.put("backend", "unrecognized");
        disk.put("mode", "global");
        Settings restored = Settings.read(store(), true);
        assertEquals("AUTO", restored.backend);
        assertEquals("SELECTED_APPS", restored.mode);
    }

    @Test public void packageValidationRejectsSelfShellAndMalformedNames() {
        Set<String> inputs = new HashSet<>(Arrays.asList(null, "", ".test", "test.", "com..pkg",
                "android", "bad/arg", "com.2invalid", "com.android.shell", "moe.xldw.bassback",
                "com.ok\n", "com.ok;bad", "com." + "a".repeat(252), "com.ex_1.ok"));
        Settings settings = new Settings(null, null, inputs, inputs, true);
        assertEquals(Set.of("com.ex_1.ok"), settings.selected);
        assertEquals(settings.selected, settings.excluded);
    }

    @Test public void snapshotsDoNotAliasMutableEditorSets() {
        Set<String> source = new HashSet<>(Set.of("com.example"));
        Settings settings = new Settings("AUTO", "SELECTED_APPS", source, source, false);
        source.clear();
        assertEquals(Set.of("com.example"), settings.selected);
        assertThrows(UnsupportedOperationException.class, settings.excluded::clear);
    }
}

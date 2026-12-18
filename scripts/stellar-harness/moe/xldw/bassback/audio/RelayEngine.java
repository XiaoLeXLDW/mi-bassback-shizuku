package moe.xldw.bassback.audio;

import android.content.Context;
import android.os.Binder;
import android.os.Bundle;
import moe.xldw.bassback.Settings;

public final class RelayEngine {
    public static int created, applied, closed;
    public static boolean failApply, failClose;
    private final Bundle state = new Bundle();

    public RelayEngine(int owner, Context context) {
        if (owner != 10510 || Binder.getCallingUid() != 2000) throw new AssertionError("Wrong identity");
        created++;
    }

    public void apply(Settings settings, boolean bypass) {
        applied++;
        if (failApply) throw new IllegalStateException("E_PERMISSION");
        state.putString("state", bypass ? "BYPASSED" : "STANDBY");
    }

    public Bundle snapshot() { return state; }
    public void close() {
        closed++;
        if (failClose) throw new IllegalStateException("E_UNREGISTER");
    }
}

package moe.xldw.bassback.audio;

import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Process;

import moe.xldw.bassback.Settings;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Only active player membership and guards determine policy lifetime. */
final class RelayPlanner {
    static final int PLAYER_STATE_STARTED = 2;
    static final int FLAG_LOW_LATENCY = 0x100;
    private static final int PER_USER_RANGE = 100_000;

    enum State { STOPPED, STANDBY, RELAYING, BYPASSED, PAUSED_BY_GUARD, ERROR }

    static final class Player {
        final int uid, piid, state, usage, flags;
        final Boolean spatialized;
        final String[] owners;

        Player(int uid, int piid, int state, int usage, int flags, Boolean spatialized,
                String... owners) {
            this.uid = uid;
            this.piid = piid;
            this.state = state;
            this.usage = usage;
            this.flags = flags;
            this.spatialized = spatialized;
            this.owners = owners;
        }
    }

    static final class Plan {
        final State state;
        final String guard;
        final Set<Integer> uids = new LinkedHashSet<>();
        final Set<String> packages = new LinkedHashSet<>();

        Plan(State state, String guard) {
            this.state = state;
            this.guard = guard;
        }
    }

    private RelayPlanner() { }

    static boolean allowedUid(int uid, int appUid) {
        // Also reject a secondary user's shell/system services, e.g. u10s2000.
        return uid >= Process.FIRST_APPLICATION_UID && uid != appUid
                && uid % PER_USER_RANGE >= Process.FIRST_APPLICATION_UID;
    }

    static boolean matches(Settings settings, Player player, int appUid) {
        if (!allowedUid(player.uid, appUid) || player.piid < 0
                || player.state != PLAYER_STATE_STARTED || player.usage != AudioAttributes.USAGE_MEDIA
                || player.owners == null || player.owners.length == 0) return false;
        boolean global = "GLOBAL_UNSPATIALIZED".equals(settings.mode);
        // UID rules also cover shared-UID siblings. Never silently include a sibling the user
        // did not select, or include a UID if any owner is on the global exclusion list.
        for (String owner : player.owners) {
            if (global ? settings.excluded.contains(owner) : !settings.selected.contains(owner)) {
                return false;
            }
        }
        return !global || !Boolean.TRUE.equals(player.spatialized)
                || (player.flags & FLAG_LOW_LATENCY) != 0;
    }

    static boolean isSpeaker(int device) {
        return device == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                || (Build.VERSION.SDK_INT >= 30 && device == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE);
    }

    static Plan evaluate(Settings settings, int appUid, List<Player> players, boolean bypass,
            int mode, int device) {
        if (bypass) return new Plan(State.BYPASSED, "");
        if (mode != AudioManager.MODE_NORMAL) return new Plan(State.PAUSED_BY_GUARD, "CALL");
        if (settings.speakerOnly && !isSpeaker(device)) return new Plan(State.PAUSED_BY_GUARD, "DEVICE");

        Plan plan = new Plan(State.RELAYING, "");
        for (Player player : players) {
            if (!matches(settings, player, appUid)) continue;
            plan.uids.add(player.uid);
            Collections.addAll(plan.packages, player.owners);
        }
        return plan.uids.isEmpty() ? new Plan(State.STANDBY, "") : plan;
    }
}

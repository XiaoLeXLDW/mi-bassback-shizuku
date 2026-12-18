package moe.xldw.bassback.audio;

import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Build;

import moe.xldw.bassback.Settings;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The public playback callback hides UID, PIID and state. Missing identity must fail closed. */
final class PlaybackInspector {
    private static final Class<?> CONFIG = AudioPlaybackConfiguration.class;
    private final Method uid = CONFIG.getMethod("getClientUid");
    private final Method piid = CONFIG.getMethod("getPlayerInterfaceId");
    private final Method state = CONFIG.getMethod("getPlayerState");
    private final Method spatialized = optional(CONFIG, "isSpatialized");
    private final Method format = optional(CONFIG, "getFormatInfo");
    private final Method allFlags = optional(AudioAttributes.class, "getAllFlags");
    private final PackageManager packages;
    private final int ownUid;

    PlaybackInspector(PackageManager packages, int ownUid) throws NoSuchMethodException {
        this.packages = packages;
        this.ownUid = ownUid;
    }

    List<RelayPlanner.Player> inspect(List<AudioPlaybackConfiguration> configs, Settings settings)
            throws ReflectiveOperationException {
        List<RelayPlanner.Player> result = new ArrayList<>();
        Map<Integer, String[]> owners = new HashMap<>();
        for (AudioPlaybackConfiguration config : configs) {
            int playerState = (int) state.invoke(config);
            if (playerState != RelayPlanner.PLAYER_STATE_STARTED) continue;
            AudioAttributes attrs = config.getAudioAttributes();
            if (attrs.getUsage() != AudioAttributes.USAGE_MEDIA) continue;
            int playerUid = (int) uid.invoke(config);
            if (playerUid < 0) throw new SecurityException("E_HIDDEN_PLAYBACK_UID");
            if (!RelayPlanner.allowedUid(playerUid, ownUid)) continue;
            int playerId = (int) piid.invoke(config);
            if (playerId < 0) throw new SecurityException("E_HIDDEN_PIID");
            String[] names = owners.computeIfAbsent(playerUid, packages::getPackagesForUid);
            if (names == null) continue;
            if ("SELECTED_APPS".equals(settings.mode) && !verified(names, playerUid, settings)) {
                continue;
            }
            int flags = allFlags == null ? attrs.getFlags() : (int) allFlags.invoke(attrs);
            result.add(new RelayPlanner.Player(playerUid, playerId, playerState, attrs.getUsage(),
                    flags, isSpatialized(config), names));
        }
        return result;
    }

    private boolean verified(String[] names, int uid, Settings settings) {
        for (String name : names) {
            if (!settings.selected.contains(name)) return false;
            try {
                if (packages.getPackageUid(name, 0) != uid) return false;
            } catch (PackageManager.NameNotFoundException removed) {
                return false;
            }
        }
        return true;
    }

    private Boolean isSpatialized(AudioPlaybackConfiguration config)
            throws ReflectiveOperationException {
        if (spatialized != null) return (Boolean) spatialized.invoke(config);
        Object info = format == null ? field(config, "mFormatInfo") : format.invoke(config);
        if (info == null) return null;
        Method getter = optional(info.getClass(), "isSpatialized");
        if (getter != null) return (Boolean) getter.invoke(info);
        Object value = field(info, "mIsSpatialized");
        if (value == null) value = field(info, "isSpatialized");
        return value instanceof Boolean ? (Boolean) value : null;
    }

    private static Method optional(Class<?> type, String name) {
        try { return type.getMethod(name); }
        catch (NoSuchMethodException ignored) { return null; }
    }

    private static Object field(Object target, String name) throws IllegalAccessException {
        try {
            Field member = target.getClass().getDeclaredField(name);
            member.setAccessible(true);
            return member.get(target);
        } catch (NoSuchFieldException ignored) {
            return null;
        }
    }

    static int mediaDevice(AudioManager manager, PcmRelay current) {
        // A paused track may have no route or still report its previous device.
        // Check the system media route while sleeping so headset changes still apply.
        if (current != null && !current.outputSleeping) {
            int routed = current.device();
            if (routed != AudioDeviceInfo.TYPE_UNKNOWN) return routed;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            int speaker = AudioDeviceInfo.TYPE_UNKNOWN;
            for (AudioDeviceInfo device : manager.getAudioDevicesForAttributes(AudioRoute.media())) {
                int type = device.getType();
                if (type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX) continue;
                if (!RelayPlanner.isSpeaker(type)) return type;
                speaker = type;
            }
            if (speaker != AudioDeviceInfo.TYPE_UNKNOWN) return speaker;
        }
        // API 29–32: connected output devices do not tell us which is actually playing.
        // Ask AudioSystem for the media route. Unknown or ambiguous routes fail the speaker guard.
        try {
            Class<?> system = Class.forName("android.media.AudioSystem");
            int mask = (int) system.getMethod("getDevicesForStream", int.class)
                    .invoke(null, AudioManager.STREAM_MUSIC);
            return (int) AudioDeviceInfo.class.getMethod("convertInternalDeviceToDeviceType", int.class)
                    .invoke(null, mask);
        } catch (ReflectiveOperationException ignored) {
            return AudioDeviceInfo.TYPE_UNKNOWN;
        }
    }
}

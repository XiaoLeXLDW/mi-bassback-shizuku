package moe.xldw.bassback;

/** Shared by the activity badge and the system tile. Keep access prompts tappable. */
final class PanelState {
    private PanelState() {}

    static int status(String state, boolean busy, boolean needsPermission) {
        if (busy) return R.string.busy;
        if (needsPermission) return R.string.auth_needed;
        return switch (state) {
            case "RELAYING" -> R.string.relaying;
            case "STANDBY" -> R.string.standby;
            case "BYPASSED" -> R.string.bypassed;
            case "PAUSED_BY_GUARD" -> R.string.paused;
            case "ERROR" -> R.string.failed;
            default -> R.string.stopped;
        };
    }

    static int hint(String state, String error, boolean needsPermission,
                    boolean emptySelection, String guard) {
        if (error.startsWith("STOP_UNCONFIRMED") || error.contains("E_RELEASE")) return R.string.hint_stop;
        if (needsPermission) return R.string.hint_access;
        if (error.contains("E_PERMISSION")) return R.string.hint_routing;
        if (error.contains("E_REGISTER_AUDIO_POLICY")) return R.string.hint_register;
        if (error.contains("E_AUDIO")) return R.string.hint_audio;
        if (error.contains("PROTOCOL_MISMATCH")) return R.string.hint_protocol;
        if (!error.isEmpty()) return R.string.hint_error;
        return switch (state) {
            case "RELAYING" -> R.string.hint_relay;
            case "STANDBY" -> emptySelection ? R.string.hint_empty : R.string.hint_standby;
            case "BYPASSED" -> R.string.hint_bypass;
            case "PAUSED_BY_GUARD" -> "CALL".equals(guard) ? R.string.hint_call : R.string.hint_device;
            case "ERROR" -> R.string.hint_error;
            default -> emptySelection ? R.string.hint_empty : R.string.intro;
        };
    }
}

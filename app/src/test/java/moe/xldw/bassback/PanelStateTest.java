package moe.xldw.bassback;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class PanelStateTest {
    @Test public void badgeAndTileReflectAllEngineStates() {
        assertEquals(R.string.stopped, PanelState.status("STOPPED", false, false));
        assertEquals(R.string.standby, PanelState.status("STANDBY", false, false));
        assertEquals(R.string.relaying, PanelState.status("RELAYING", false, false));
        assertEquals(R.string.bypassed, PanelState.status("BYPASSED", false, false));
        assertEquals(R.string.paused, PanelState.status("PAUSED_BY_GUARD", false, false));
        assertEquals(R.string.failed, PanelState.status("ERROR", false, false));
    }

    @Test public void unavailableManagerNeedsActionAndBusyOperationTakesPrecedence() {
        assertEquals(R.string.auth_needed, PanelState.status("ERROR", false, true));
        assertEquals(R.string.busy, PanelState.status("ERROR", true, true));
    }

    @Test public void stopWarningPrecedesGenericPermissionPrompt() {
        assertEquals(R.string.hint_stop, PanelState.hint("ERROR", "STOP_UNCONFIRMED · BIND_TIMEOUT",
                true, false, ""));
        assertEquals(R.string.hint_access, PanelState.hint("ERROR", "PERMISSION_DENIED",
                true, false, ""));
    }

    @Test public void guardReasonExplainsWhenPlaybackResumes() {
        assertEquals(R.string.hint_call, PanelState.hint("PAUSED_BY_GUARD", "", false, false, "CALL"));
        assertEquals(R.string.hint_device, PanelState.hint("PAUSED_BY_GUARD", "", false, false, "DEVICE"));
    }

    @Test public void nestedErrorsKeepSpecificRoutingAdvice() {
        assertEquals(R.string.hint_routing, PanelState.hint("ERROR", "E_SETUP E_AUDIO E_PERMISSION",
                false, false, ""));
        assertEquals(R.string.hint_register, PanelState.hint("ERROR", "E_AUDIO E_REGISTER_AUDIO_POLICY -1",
                false, false, ""));
        assertEquals(R.string.hint_stop, PanelState.hint("ERROR", "E_RELEASE E_AUDIO", false, false, ""));
    }

    @Test public void distinguishEmptySelectionFromOrdinaryStandby() {
        assertEquals(R.string.hint_empty, PanelState.hint("STANDBY", "", false, true, ""));
        assertEquals(R.string.hint_standby, PanelState.hint("STANDBY", "", false, false, ""));
        assertEquals(R.string.hint_bypass, PanelState.hint("BYPASSED", "", false, true, ""));
    }
}

package moe.xldw.bassback.audio;

import moe.xldw.bassback.Settings;
import moe.xldw.bassback.audio.RelayPlanner.Plan;
import moe.xldw.bassback.audio.RelayPlanner.Player;
import moe.xldw.bassback.audio.RelayPlanner.State;

import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class RelayPlannerTest {
    private static final int SELF = 10150;
    private static final int XHS = 10337;
    private static final int MUSIC = 10555;
    private static final String APP = "com.xingin.xhs";
    private static final String OTHER = "dev.example.music";
    private static final String GAME = "dev.example.game";
    private static final int NORMAL = 0, CALL = 3, SPEAKER = 2, HEADSET = 3;
    private static final Settings SELECTED = new Settings("AUTO", "SELECTED_APPS",
            Set.of(APP), Set.of(GAME), true);
    private static final Settings GLOBAL = new Settings("AUTO", "GLOBAL_UNSPATIALIZED",
            Set.of(APP), Set.of(GAME), true);
    private static final Player PLAYING = player(XHS, 11, APP);

    private static Player player(int uid, int piid, String... names) {
        return new Player(uid, piid, 2, 1, 0, false, names);
    }

    private Plan targets(Settings settings, Player... players) {
        return RelayPlanner.evaluate(settings, SELF, List.of(players), false, NORMAL, SPEAKER);
    }

    private Plan guarded(boolean bypass, int mode, int device) {
        return RelayPlanner.evaluate(SELECTED, SELF, List.of(PLAYING), bypass, mode, device);
    }

    @Test public void selectedFollowsPackageThroughReinstallAndIgnoresSpatialFlag() {
        Player reinstalled = new Player(MUSIC, 5, 2, 1, 0, true, APP);
        Plan plan = targets(SELECTED, reinstalled, player(XHS, 9, OTHER));
        assertEquals(Set.of(MUSIC), plan.uids);
        assertEquals(Set.of(APP), plan.packages);
    }

    @Test public void refusesSelfAndPrivilegedUidsInBothModes() {
        for (int uid : new int[] {-1, 0, 1000, 1041, 2000, 9999, SELF, 102000}) {
            assertFalse(RelayPlanner.allowedUid(uid, SELF));
            for (Settings settings : List.of(SELECTED, GLOBAL)) {
                assertEquals(State.STANDBY, targets(settings, player(uid, 8, APP)).state);
            }
        }
        assertTrue(RelayPlanner.allowedUid(10000, SELF));
    }

    @Test public void neverRoutesPausedGamesVoiceOrUnknownOwners() {
        for (Settings settings : List.of(SELECTED, GLOBAL)) {
            assertEquals(State.STANDBY, targets(settings,
                    new Player(XHS, 10, 3, 1, 0, false, APP),
                    new Player(XHS, 11, 2, 2, 0, false, APP),
                    new Player(XHS, 12, 2, 14, 0, false, APP),
                    player(XHS, -1, APP), player(XHS, 14)).state);
        }
    }

    @Test public void sharedUidRequiresEveryOwnerToBePermitted() {
        Player shared = player(XHS, 13, APP, GAME);
        assertFalse(RelayPlanner.matches(SELECTED, shared, SELF));
        assertFalse(RelayPlanner.matches(GLOBAL, shared, SELF));
        assertTrue(RelayPlanner.matches(GLOBAL, player(XHS, 14, APP, OTHER), SELF));
    }

    @Test public void globalIncludesOnlyNonSpatialLowLatencyOrLegacyMediaOutsideExclusions() {
        assertFalse(RelayPlanner.matches(GLOBAL, new Player(MUSIC, 8, 2, 1, 0, true, OTHER), SELF));
        assertTrue(RelayPlanner.matches(GLOBAL, new Player(MUSIC, 8, 2, 1, 0x900, true, OTHER), SELF));
        assertTrue(RelayPlanner.matches(GLOBAL, new Player(MUSIC, 8, 2, 1, 0, null, OTHER), SELF));
        assertTrue(RelayPlanner.matches(GLOBAL, player(MUSIC, 8, OTHER), SELF));
        assertFalse(RelayPlanner.matches(GLOBAL, player(MUSIC, 8, GAME), SELF));
    }

    @Test public void mixMembershipExpandsDeduplicatesAndContractsWithActiveMedia() {
        Player other = player(MUSIC, 56, OTHER);
        assertEquals(Set.of(XHS), targets(GLOBAL, PLAYING).uids);
        assertEquals(Set.of(XHS, MUSIC), targets(GLOBAL, PLAYING, other,
                player(MUSIC, 57, OTHER)).uids);
        assertEquals(Set.of(MUSIC), targets(GLOBAL, other).uids);
        assertEquals(State.STANDBY, targets(GLOBAL).state);
    }

    @Test public void sameStartedPlayerKeepsPolicyWithoutANewPlayerEvent() {
        for (Settings settings : List.of(SELECTED, GLOBAL)) {
            for (int tick = 0; tick < 100; tick++) {
                Plan plan = targets(settings, PLAYING);
                assertEquals(State.RELAYING, plan.state);
                assertEquals(Set.of(XHS), plan.uids);
                assertEquals(Set.of(APP), plan.packages);
            }
        }
    }

    @Test public void changingPlayersWithinUidPreservesMixMembership() {
        Player newPlayer = player(XHS, 12, APP);
        assertEquals(Set.of(XHS), targets(SELECTED, PLAYING, newPlayer).uids);
        assertEquals(Set.of(XHS), targets(SELECTED, newPlayer).uids);
        assertEquals(Set.of(XHS), targets(SELECTED, PLAYING).uids);
    }

    @Test public void pausedPlayerCanResumeUsingItsOldPiid() {
        assertEquals(State.RELAYING, targets(SELECTED, PLAYING).state);
        Player paused = new Player(XHS, PLAYING.piid, 3, 1, 0, false, APP);
        assertEquals(State.STANDBY, targets(SELECTED, paused).state);
        assertEquals(State.RELAYING, targets(SELECTED, PLAYING).state);
    }

    @Test public void lastTargetLeavingStartedPlansStandbyEvenWhenOtherAppsPlay() {
        Player ignored = player(MUSIC, 13, GAME);
        Player stopped = new Player(XHS, PLAYING.piid, 4, 1, 0, false, APP);
        for (Settings settings : List.of(SELECTED, GLOBAL)) {
            assertEquals(State.RELAYING, targets(settings, ignored, PLAYING).state);
            Plan plan = targets(settings, ignored, stopped);
            assertEquals(State.STANDBY, plan.state);
            assertTrue(plan.uids.isEmpty());
            assertTrue(plan.packages.isEmpty());
            assertEquals(State.STANDBY, targets(settings).state);
        }
    }

    @Test public void bypassDeregistersAndRestoresTheSamePlayer() {
        assertEquals(State.RELAYING, targets(SELECTED, PLAYING).state);
        Plan bypass = guarded(true, NORMAL, SPEAKER);
        assertEquals(State.BYPASSED, bypass.state);
        assertTrue(bypass.uids.isEmpty());
        assertEquals(State.RELAYING, guarded(false, NORMAL, SPEAKER).state);
        assertTrue(guarded(true, NORMAL, SPEAKER).uids.isEmpty());
    }

    @Test public void phoneAndVoipModesSuspendThenResume() {
        for (int mode : new int[] {1, 2, CALL, 4}) {
            Plan held = guarded(false, mode, SPEAKER);
            assertEquals(State.PAUSED_BY_GUARD, held.state);
            assertTrue(held.uids.isEmpty());
            assertEquals("CALL", held.guard);
            assertEquals(State.RELAYING, guarded(false, NORMAL, SPEAKER).state);
        }
    }

    @Test public void speakerGuardFailsClosedAndCanBeExplicitlyDisabled() {
        Settings unrestricted = new Settings("AUTO", SELECTED.mode, SELECTED.selected,
                SELECTED.excluded, false);
        for (int device : new int[] {0, HEADSET, 8, 11, 22, 26}) {
            Plan held = guarded(false, NORMAL, device);
            assertEquals(State.PAUSED_BY_GUARD, held.state);
            assertEquals("DEVICE", held.guard);
            assertTrue(held.uids.isEmpty());
            assertEquals(State.RELAYING, guarded(false, NORMAL, SPEAKER).state);
            assertEquals(State.RELAYING, RelayPlanner.evaluate(unrestricted, SELF, List.of(PLAYING),
                    false, NORMAL, device).state);
        }
    }
}

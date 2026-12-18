package moe.xldw.bassback.audio;

import moe.xldw.bassback.Settings;
import moe.xldw.bassback.audio.RelayPlanner.Plan;
import moe.xldw.bassback.audio.RelayPlanner.Player;
import moe.xldw.bassback.audio.RelayPlanner.State;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** Real policy transitions and PCM lifecycle with a virtual control clock and substitute audio I/O. */
public final class PolicyWindowTest {
    private static final String APP = "com.xingin.xhs";
    private static final Settings SELECTED = new Settings("AUTO", "SELECTED_APPS",
            Set.of(APP, "dev.example.music"), Set.of(), true);
    private static final Player XHS = new Player(10337, 1, 2, 1, 0x900, false, APP);
    private static final Player OTHER = new Player(10555, 2, 2, 1, 0, false, "dev.example.music");
    private final List<PcmRelayTest.FakePort> ports = new ArrayList<>();
    private PcmRelay relay;
    private long pending = -1;
    private int schedules;
    private long now;
    private final RelayEngine.PolicyWindow window = new RelayEngine.PolicyWindow(plan -> {
        assertNull("must release old policy first", relay);
        PcmRelayTest.FakePort port = new PcmRelayTest.FakePort();
        ports.add(port);
        relay = port.session();
        relay.start();
        assertTrue(port.written.await(2, TimeUnit.SECONDS));
    }, () -> {
        if (relay != null) relay.close();
        relay = null;
    }, delay -> {
        assertEquals(-1, pending);
        pending = now + delay;
        schedules++;
    }, () -> pending = -1);

    private Plan update(long time, Player... players) throws Exception {
        return evaluate(time, SELECTED, false, 0, 2, players);
    }

    private Plan evaluate(long time, Settings settings, boolean bypass, int mode, int device,
            Player... players) throws Exception {
        now = time;
        return window.update(RelayPlanner.evaluate(settings, 10150, List.of(players),
                bypass, mode, device), settings, now);
    }

    private void gap() throws Exception {
        Plan playing = update(0, XHS);
        assertSame(playing, update(100));
        assertEquals(State.RELAYING, playing.state);
        assertEquals(Set.of(APP), playing.packages);
        assertEquals(900, pending);
    }

    private void assertStopped() {
        assertNull(relay);
        assertEquals(-1, pending);
        ports.get(0).verifyRelease();
    }

    @After public void cleanup() { window.close(); }

    @Test public void fourteenAndThreeHundredMsGapsReuseTheSamePolicy() throws Exception {
        gap();
        PcmRelay original = relay;
        update(114, XHS);
        assertEquals(-1, pending);
        update(400);
        update(700, new Player(XHS.uid, 99, 2, 1, 0, false, APP));
        assertSame(original, relay);
        assertEquals(-1, pending);
        assertEquals(1, ports.size());
        assertFalse(ports.get(0).events.contains("unregister"));
    }

    @Test public void repeatedPollsCannotExtendDeadlineAndIdleNeverArmsIt() throws Exception {
        gap();
        for (long tick : new long[] {300, 500, 700, 899}) {
            assertEquals(State.RELAYING, update(tick).state);
            assertEquals(900, pending);
        }
        assertEquals(State.STANDBY, update(pending).state);
        assertStopped();
        update(2000);
        assertEquals(1, schedules);
        assertStopped();
    }

    @Test public void expiryRechecksPlaybackAndNextGapHasItsOwnDeadline() throws Exception {
        gap();
        assertEquals(State.RELAYING, update(pending, XHS).state);
        assertEquals(-1, pending);
        update(950);
        assertEquals(1750, pending);
        assertEquals(1, ports.size());
        assertFalse(ports.get(0).events.contains("unregister"));
    }

    @Test public void bypassCancelsImmediately() throws Exception {
        gap();
        assertEquals(State.BYPASSED, evaluate(101, SELECTED, true, 0, 2).state);
        assertStopped();
    }

    @Test public void callCancelsImmediately() throws Exception {
        gap();
        assertEquals("CALL", evaluate(101, SELECTED, false, 3, 2).guard);
        assertStopped();
    }

    @Test public void headsetCancelsImmediately() throws Exception {
        gap();
        assertEquals("DEVICE", evaluate(101, SELECTED, false, 0, 8).guard);
        assertStopped();
    }

    @Test public void replacementUidSwitchesImmediatelyAndOnlyOnce() throws Exception {
        gap();
        assertEquals(Set.of(OTHER.uid), update(101, OTHER).uids);
        assertEquals(-1, pending);
        ports.get(0).verifyRelease();
        update(900, OTHER);
        assertEquals(2, ports.size());
        assertFalse(ports.get(1).events.contains("unregister"));
    }

    @Test public void explicitDeselectionDoesNotRetainOldUid() throws Exception {
        gap();
        Settings empty = new Settings("AUTO", SELECTED.mode, Set.of(), Set.of(), true);
        assertEquals(State.STANDBY, evaluate(101, empty, false, 0, 2, XHS).state);
        assertStopped();
    }

    @Test public void closeDuringGapDoesNotWaitForTheTimer() throws Exception {
        gap();
        window.close();
        assertStopped();
    }
}

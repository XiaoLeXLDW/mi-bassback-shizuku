package moe.xldw.bassback.audio;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class PcmRelayTest {
    static class FakePort implements PcmRelay.Port {
        final List<String> events = new ArrayList<>();
        final CountDownLatch written = new CountDownLatch(1);
        final CountDownLatch failed = new CountDownLatch(1);
        final AtomicLong clock = new AtomicLong();
        short[] samples;
        short[] onPause;
        int registerStatus;
        int framesRead;
        int framesWritten;
        String fault = "";

        PcmRelay session() { return new PcmRelay(this, clock::get, failed::countDown); }

        @Override public void openOutput() { events.add("open"); }

        @Override public int registerAudioPolicy() {
            events.add("register");
            if (fault.equals("reply")) throw new IllegalStateException("registration reply lost");
            return registerStatus;
        }

        @Override public void startLoopback() {
            events.add("start");
            if (fault.equals("start")) throw new IllegalStateException("input unavailable");
        }

        @Override public void prioritize() { events.add("urgent"); }

        @Override public int read(short[] data, int offset, int count) {
            samples = data;
            if (fault.equals("read")) return -6;
            if (framesRead >= 960 && !fault.equals("stall") && !fault.equals("backlog")) return 0;
            int n = Math.min(count, 240);
            Arrays.fill(data, offset, offset + n, (short) 9);
            framesRead += n;
            return n;
        }

        @Override public int write(short[] data, int offset, int count) {
            if (fault.equals("write")) return -3;
            if (fault.equals("stall") || (fault.equals("backlog") && framesRead == 960)) {
                clock.addAndGet(10);
                return 0;
            }
            int n = Math.min(count, 120);
            framesWritten += n;
            if (framesWritten == 960) written.countDown();
            return n;
        }

        @Override public int device() { return 2; }
        @Override public int underruns() { return 7; }

        @Override public void stopInput() { events.add("stop"); }

        @Override public void resumeOutput() { events.add("resume"); }

        @Override public void pause() {
            events.add("pause");
            if (samples != null) onPause = samples.clone();
            if (fault.equals("pause")) throw new IllegalStateException("pause");
        }

        @Override public void flush() { events.add("flush"); }
        @Override public void releaseOutput() { events.add("releaseTrack"); }

        @Override public void unregisterAudioPolicy() {
            events.add("unregister");
            if (fault.equals("unregister")) throw new IllegalStateException("unregister");
        }

        @Override public void releaseInput() { events.add("releaseRecord"); }

        void verifyRelease() {
            assertEquals(List.of("pause", "flush", "releaseTrack", "unregister", "releaseRecord"),
                    events.subList(events.size() - 5, events.size()));
            assertEquals(1, events.stream().filter("unregister"::equals).count());
            if (samples != null) assertArrayEquals(new short[960], onPause);
        }
    }

    private record Block(long time, short[] data) { }

    private static Block block(long time, int value) {
        short[] data = new short[960];
        Arrays.fill(data, (short) value);
        return new Block(time, data);
    }

    /** Deliver timed input in partial reads, then signal once the pump asks for another block. */
    private static final class TimedPort extends FakePort {
        final Block[] input;
        final CountDownLatch drained = new CountDownLatch(1);
        final List<short[]> output = new ArrayList<>();
        final List<Long> pauseTimes = new ArrayList<>();
        final List<Long> resumeTimes = new ArrayList<>();
        int next;
        boolean backpressure;
        short[] writing;

        TimedPort(Block... input) { this.input = input; }

        @Override public int read(short[] data, int offset, int count) {
            samples = data;
            if (next == input.length) {
                drained.countDown();
                return 0;
            }
            Block current = input[next];
            if (offset == 0) clock.set(current.time());
            int n = Math.min(240, count);
            System.arraycopy(current.data(), offset, data, offset, n);
            if (offset + n == 960) next++;
            return n;
        }

        @Override public void pause() {
            pauseTimes.add(clock.get());
            super.pause();
        }

        @Override public void resumeOutput() {
            super.resumeOutput();
            resumeTimes.add(clock.get());
            if (fault.equals("resume")) throw new IllegalStateException("resume");
            backpressure = true;
        }

        @Override public int write(short[] data, int offset, int count) {
            if (offset == 0) {
                events.add("write");
                writing = new short[960];
            }
            if (backpressure && offset > 0) {
                // Simulate a short write, then a delay beyond the normal 10 ms budget.
                clock.addAndGet(fault.equals("wakeStall") ? 500 : 12);
                backpressure = false;
                events.add("busy");
                return 0;
            }
            int n = Math.min(120, count);
            System.arraycopy(data, offset, writing, offset, n);
            if (offset + n == 960) output.add(writing);
            return n;
        }
    }

    @Test public void sleepAt1500msPausesAndFlushesOnceWhilePolicyRemainsRegistered() throws Exception {
        TimedPort port = new TimedPort(block(0, 0), block(1499, 8), block(1500, -8),
                block(10_000, 0), block(600_000, 8));
        PcmRelay session = port.session();
        try (session) {
            session.start();
            assertTrue(port.drained.await(3, TimeUnit.SECONDS));
            assertTrue(session.outputSleeping);
            assertEquals(List.of(1500L), port.pauseTimes);
            assertEquals(List.of("open", "register", "start", "urgent", "write", "write",
                    "pause", "flush"), port.events);
            assertEquals(2, session.blocks);
            assertEquals(0, session.signalBlocks);
        }
        assertFalse(session.outputSleeping);
        port.verifyRelease();
    }

    @Test public void longMuteWakesBeforeFirstWriteAndKeepsEntireBlockAcrossBackpressure() throws Exception {
        for (long duration : new long[] {10_000, 600_000}) {
            Block wake = block(duration, 0);
            wake.data()[0] = -9;
            wake.data()[959] = Short.MAX_VALUE;
            TimedPort port = new TimedPort(block(0, 0), block(1500, 0),
                    block(duration - 10, 0), wake);
            PcmRelay session = port.session();
            try (session) {
                session.start();
                assertTrue(port.drained.await(3, TimeUnit.SECONDS));
                assertFalse(session.outputSleeping);
                assertEquals(List.of(duration), port.resumeTimes);
                assertEquals(List.of("open", "register", "start", "urgent", "write",
                        "pause", "flush", "resume", "write", "busy"), port.events);
                assertEquals(2, port.output.size());
                assertArrayEquals(wake.data(), port.output.get(1));
                assertEquals(2, session.blocks);
                assertEquals(1, session.signalBlocks);
            }
            port.verifyRelease();
        }
    }

    @Test public void signalRestartsSilenceWindowAndRepeatedMutesUseOnePolicy() throws Exception {
        TimedPort port = new TimedPort(block(0, 0), block(1499, 9), block(1500, 8),
                block(2999, 0), block(3000, 0), block(5000, -9), block(5050, 0),
                block(6550, 0), block(9000, 9));
        try (PcmRelay session = port.session()) {
            session.start();
            assertTrue(port.drained.await(3, TimeUnit.SECONDS));
            assertEquals(List.of(3000L, 6550L), port.pauseTimes);
            assertEquals(List.of(5000L, 9000L), port.resumeTimes);
            assertEquals(3, session.signalBlocks);
            assertEquals(1, port.events.stream().filter("register"::equals).count());
            assertFalse(port.events.contains("unregister"));
        }
        port.verifyRelease();
    }

    @Test public void failedResumeOrStalledWakeStillReleasesPolicyAndWipesSamples() throws Exception {
        for (String fault : List.of("resume", "wakeStall")) {
            TimedPort port = new TimedPort(block(0, 0), block(1500, 0), block(60_000, 9));
            port.fault = fault;
            try (PcmRelay session = port.session()) {
                session.start();
                assertTrue(port.failed.await(3, TimeUnit.SECONDS));
                assertEquals(fault.equals("resume") ? "resume" : "E_TRACK_STALLED",
                        session.failure.getMessage());
                assertEquals(0, session.signalBlocks);
            }
            port.verifyRelease();
        }
    }

    @Test public void signalThresholdIncludesBothSignedExtremes() {
        assertFalse(PcmRelay.hasSignal(new short[] {0, 8, -8}));
        for (short value : new short[] {9, -9, Short.MIN_VALUE, Short.MAX_VALUE}) {
            assertTrue(PcmRelay.hasSignal(new short[] {value}));
        }
    }

    @Test public void partialIoAssemblesTenMillisecondsAndStopReleasesOnce() throws Exception {
        FakePort port = new FakePort();
        PcmRelay session = port.session();
        try (session) {
            session.start();
            assertTrue(port.written.await(3, TimeUnit.SECONDS));
            assertEquals(2, session.device());
        }
        session.close();
        assertEquals(960, port.framesWritten);
        assertEquals(1, session.blocks);
        assertEquals(1, session.signalBlocks);
        assertEquals(7, session.underruns());
        assertTrue(port.events.contains("stop"));
        port.verifyRelease();
    }

    @Test public void failedRegistrationDoesNotClaimOrRemoveUnownedPolicy() {
        FakePort port = new FakePort();
        port.registerStatus = -7;
        try (PcmRelay session = port.session()) {
            assertTrue(assertThrows(IllegalStateException.class, session::start)
                    .getMessage().contains("-7"));
        }
        assertEquals(List.of("open", "register", "pause", "flush", "releaseTrack", "releaseRecord"),
                port.events);
    }

    @Test public void lostRegistrationReplyStillAttemptsRevocation() {
        FakePort port = new FakePort();
        port.fault = "reply";
        try (PcmRelay session = port.session()) {
            assertThrows(IllegalStateException.class, session::start);
        }
        port.verifyRelease();
    }

    @Test public void inputFailureAfterRegistrationStillUnregisters() {
        FakePort port = new FakePort();
        port.fault = "start";
        try (PcmRelay session = port.session()) {
            assertThrows(IllegalStateException.class, session::start);
        }
        port.verifyRelease();
    }

    @Test public void asynchronousReadWriteAndStallFailuresAllUnregister() throws Exception {
        for (String error : List.of("read", "write", "stall")) {
            FakePort port = new FakePort();
            port.fault = error;
            try (PcmRelay session = port.session()) {
                session.start();
                assertTrue(port.failed.await(3, TimeUnit.SECONDS));
                assertNotNull(session.failure);
            }
            port.verifyRelease();
        }
    }

    @Test public void writeBacklogDropsOldTailAndContinuesWithNextBlock() throws Exception {
        FakePort port = new FakePort();
        port.fault = "backlog";
        try (PcmRelay session = port.session()) {
            session.start();
            assertTrue(port.written.await(3, TimeUnit.SECONDS));
        }
        assertTrue(port.framesRead >= 1920);
        assertEquals(10, port.clock.get());
        port.verifyRelease();
    }

    @Test public void pauseAndUnregisterErrorsAreSurfacedWithoutLeakingInput() throws Exception {
        for (String error : List.of("pause", "unregister")) {
            FakePort port = new FakePort();
            port.fault = error;
            PcmRelay session = port.session();
            session.start();
            try {
                assertTrue(port.written.await(3, TimeUnit.SECONDS));
            } finally {
                assertTrue(assertThrows(IllegalStateException.class, session::close)
                        .getMessage().contains("E_RELEASE"));
            }
            port.verifyRelease();
        }
    }
}

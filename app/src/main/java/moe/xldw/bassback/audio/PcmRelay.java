package moe.xldw.bassback.audio;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/** Single-use session. Only the pump owns sample memory, including its destruction. */
final class PcmRelay implements AutoCloseable {
    static final int RATE = 48_000;
    static final int BLOCK_SIZE = RATE / 100 * 2;
    static final long IDLE_OUTPUT_SLEEP_MS = 1_500;
    private static final long WRITE_BUDGET_MS = 10;
    private static final long STALL_MS = 500;

    interface Port {
        void openOutput() throws Exception;
        int registerAudioPolicy() throws Exception;
        void startLoopback() throws Exception;
        void prioritize();
        int read(short[] data, int offset, int count);
        int write(short[] data, int offset, int count);
        int device();
        int underruns();
        void stopInput();
        void resumeOutput();
        void pause();
        void flush();
        void releaseOutput();
        void unregisterAudioPolicy() throws Exception;
        void releaseInput();
    }

    private final Port port;
    private final LongSupplier clock;
    private final Runnable onFailure;
    private final AtomicBoolean stopping = new AtomicBoolean();
    private final Thread worker = new Thread(this::pump, "BassBack PCM");
    private final short[] samples = new short[BLOCK_SIZE];
    private boolean revokeOnExit;
    private boolean released;
    private int finalUnderruns;
    private volatile Throwable releaseFailure;
    volatile Throwable failure;
    volatile boolean outputSleeping;
    volatile long blocks;
    volatile long signalBlocks;

    PcmRelay(Port port, LongSupplier clock, Runnable onFailure) {
        this.port = port;
        this.clock = clock;
        this.onFailure = onFailure;
    }

    void start() throws Exception {
        boolean launched = false;
        try {
            port.openOutput();
            // A thrown Binder reply does not prove the server failed to commit.
            // Only a definitive rejection lets us skip the cleanup attempt.
            revokeOnExit = true;
            int status = port.registerAudioPolicy();
            revokeOnExit = status == 0;
            if (status != 0) throw new IllegalStateException("E_REGISTER_AUDIO_POLICY " + status);
            port.startLoopback();
            worker.start();
            launched = true;
        } finally {
            if (!launched) release();
        }
    }

    private void pump() {
        try {
            port.prioritize();
            int filled = 0;
            long lastWriteMs = clock.getAsLong();
            long silenceSinceMs = -1;
            while (!stopping.get()) {
                int read = port.read(samples, filled, samples.length - filled);
                if (stopping.get()) break;
                if (read < 0) throw new IllegalStateException("E_SUBMIX_READ " + read);
                if (read == 0) {
                    Thread.sleep(outputSleeping ? 4 : 1);
                    continue;
                }
                filled += read;
                if (filled < samples.length) continue;
                filled = 0;

                // A muted player can resume on the very same STARTED track. Keep
                // draining the submix and only suspend the physical output.
                boolean signal = hasSignal(samples);
                boolean waking = outputSleeping && signal;
                if (signal) {
                    silenceSinceMs = -1;
                    if (waking) {
                        port.resumeOutput();
                        outputSleeping = false;
                        lastWriteMs = clock.getAsLong();
                    }
                } else {
                    if (outputSleeping) continue;
                    long now = clock.getAsLong();
                    if (silenceSinceMs < 0) silenceSinceMs = now;
                    if (now - silenceSinceMs >= IDLE_OUTPUT_SLEEP_MS) {
                        port.pause();
                        port.flush();
                        outputSleeping = true;
                        continue;
                    }
                }

                // Preserve the entire wake block across partial/zero writes.
                // A genuinely stalled track still fails within the normal stall limit.
                int offset = 0;
                long deadline = waking ? lastWriteMs + STALL_MS : clock.getAsLong() + WRITE_BUDGET_MS;
                while (offset < samples.length && !stopping.get()) {
                    int written = port.write(samples, offset, samples.length - offset);
                    if (written < 0) throw new IllegalStateException("E_TRACK_WRITE " + written);
                    offset += written;
                    if (offset == samples.length) break;
                    // Bound latency: discard an overdue tail instead of growing a FIFO.
                    if (clock.getAsLong() >= deadline) break;
                    if (written == 0) Thread.sleep(1);
                }
                long now = clock.getAsLong();
                if (offset == samples.length) {
                    lastWriteMs = now;
                    blocks++;
                    if (signal) signalBlocks++;
                } else if (now - lastWriteMs >= STALL_MS) {
                    throw new IllegalStateException("E_TRACK_STALLED");
                }
            }
        } catch (Throwable e) {
            if (!stopping.get()) failure = e;
        } finally {
            release();
            if (failure != null || releaseFailure != null) onFailure.run();
        }
    }

    static boolean hasSignal(short[] samples) {
        for (short sample : samples) {
            if (Math.abs((int) sample) > 8) return true;
        }
        return false;
    }

    synchronized int device() {
        return released ? 0 : port.device();
    }

    synchronized int underruns() {
        return released ? finalUnderruns : port.underruns();
    }

    @Override public void close() {
        if (stopping.compareAndSet(false, true)) {
            synchronized (this) {
                if (!released) {
                    // Unblock the reader. Writes are nonblocking and check stopping every 1 ms.
                    // The pump pauses output immediately after wiping its buffer in finally.
                    try { port.stopInput(); } catch (RuntimeException ignored) { }
                }
            }
        }
        boolean interrupted = false;
        while (worker.isAlive()) {
            try { worker.join(); }
            catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (releaseFailure != null) {
            throw new IllegalStateException("E_RELEASE " + releaseFailure, releaseFailure);
        }
    }

    private synchronized void release() {
        Arrays.fill(samples, (short) 0);
        try {
            try { finalUnderruns = port.underruns(); } catch (RuntimeException ignored) { }
            cleanup(port::pause);
            cleanup(port::flush);
            cleanup(port::releaseOutput);
        } finally {
            try {
                if (revokeOnExit) cleanup(port::unregisterAudioPolicy);
            } finally {
                cleanup(port::releaseInput);
                outputSleeping = false;
                released = true;
            }
        }
    }

    private interface Cleanup { void run() throws Exception; }

    private void cleanup(Cleanup action) {
        try {
            action.run();
        } catch (Throwable e) {
            if (releaseFailure == null) releaseFailure = e;
            else if (releaseFailure != e) releaseFailure.addSuppressed(e);
        }
    }
}

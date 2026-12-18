package moe.xldw.bassback.audio;

import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.Spatializer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import moe.xldw.bassback.Settings;
import moe.xldw.bassback.audio.RelayPlanner.Plan;
import moe.xldw.bassback.audio.RelayPlanner.State;

import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.LongConsumer;

/** Binder commands and callbacks meet on one control looper. Only RELAYING owns a PCM thread. */
public final class RelayEngine implements AutoCloseable {
    static final long STANDBY_DEBOUNCE_MS = 800L;
    private final int appUid;
    private final Context serviceContext;
    private final HandlerThread control = new HandlerThread("BassBack routing");
    private Handler handler;
    private boolean closed;
    private volatile Bundle published;

    // All fields below belong to the control looper.
    private Context context;
    private AudioManager manager;
    private PlaybackInspector inspector;
    private Runnable removeModeListener;
    private Settings settings;
    private boolean bypass;
    private boolean watching;
    private int device;
    private int lastMode;
    private Plan idlePlan;
    private PcmRelay relay;
    private final Runnable recheckStandby = () -> refresh(null);
    private final PolicyWindow policy = new PolicyWindow(this::startRelay, this::stopRelay,
            delay -> {
                if (!handler.postDelayed(recheckStandby, delay)) throw new IllegalStateException("E_ROUTING_LOOP");
            }, () -> handler.removeCallbacks(recheckStandby));
    private long blocks, signalBlocks;
    private int underruns;
    private String error = "";
    private IllegalStateException releaseFailure;

    private final AudioManager.AudioPlaybackCallback playback = new AudioManager.AudioPlaybackCallback() {
        @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
            refresh(configs);
        }
    };
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) { refresh(null); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { refresh(null); }
    };
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            try {
                // Once idle, rely on the playback callback. No per-player inspection or
                // package manager traffic is needed until a guard changes or a player starts.
                if (watching && relay == null && idlePlan != null && manager.getMode() == lastMode
                        && device == PlaybackInspector.mediaDevice(manager, null)) {
                    publish(idlePlan);
                } else {
                    refresh(null);
                }
            } catch (Throwable e) {
                fail(e);
            }
            handler.removeCallbacks(this);
            if (watching) handler.postDelayed(this, relay == null ? 1000 : 200);
        }
    };

    public RelayEngine(int appUid) {
        this(appUid, null);
    }

    public RelayEngine(int appUid, Context serviceContext) {
        this.appUid = appUid;
        this.serviceContext = serviceContext;
        publish(new Plan(State.STOPPED, ""));
    }

    public synchronized void apply(Settings next, boolean bypassed) {
        if (closed) throw new IllegalStateException("E_ENGINE_CLOSED");
        if (handler == null) {
            control.start();
            handler = new Handler(control.getLooper());
        }
        sync(() -> {
            if (!error.isEmpty()) throw new IllegalStateException(error);
            settings = next;
            bypass = bypassed;
            try {
                if (!watching) watch();
                evaluate(null);
            } catch (Throwable e) {
                fail(e);
                throw new IllegalStateException(error, e);
            }
        });
    }

    public Bundle snapshot() {
        return new Bundle(published);
    }

    private void watch() throws Exception {
        context = PrivilegedAudioContext.create(serviceContext);
        manager = context.getSystemService(AudioManager.class);
        if (manager == null) throw new IllegalStateException("E_AUDIO_MANAGER");
        inspector = new PlaybackInspector(context.getPackageManager(), appUid);
        manager.registerAudioPlaybackCallback(playback, handler);
        manager.registerAudioDeviceCallback(devices, handler);
        if (Build.VERSION.SDK_INT >= 31) {
            AudioManager.OnModeChangedListener listener = mode -> refresh(null);
            manager.addOnModeChangedListener(handler::post, listener);
            removeModeListener = () -> manager.removeOnModeChangedListener(listener);
        }
        watching = true;
        handler.postDelayed(poll, 200);
    }

    private void refresh(List<AudioPlaybackConfiguration> configs) {
        if (!watching) return;
        try {
            evaluate(configs);
        } catch (Throwable e) {
            fail(e);
        }
    }

    private void evaluate(List<AudioPlaybackConfiguration> configs) throws Throwable {
        if (relay != null && relay.failure != null) throw relay.failure;
        if (bypass) policy.close();
        int mode = manager.getMode();
        if (mode != AudioManager.MODE_NORMAL) policy.close();
        device = PlaybackInspector.mediaDevice(manager, relay);
        if (settings.speakerOnly && !RelayPlanner.isSpeaker(device)) policy.close();
        if (configs == null) configs = manager.getActivePlaybackConfigurations();
        Plan plan = RelayPlanner.evaluate(settings, appUid, inspector.inspect(configs, settings),
                bypass, mode, device);
        try {
            plan = policy.update(plan, settings, SystemClock.elapsedRealtime());
        } catch (AudioRoute.CallStarted raced) {
            policy.close();
            plan = new Plan(State.PAUSED_BY_GUARD, "CALL");
            mode = AudioManager.MODE_IN_CALL;
        }
        lastMode = mode;
        idlePlan = relay == null ? plan : null;
        publish(plan);
    }

    private void startRelay(Plan plan) throws Exception {
        AudioRoute route = new AudioRoute(context, manager, appUid, plan.uids, handler,
                () -> refresh(null));
        relay = new PcmRelay(route, SystemClock::elapsedRealtime,
                () -> handler.post(() -> refresh(null)));
        relay.start();
        handler.removeCallbacks(poll);
        handler.postDelayed(poll, 200);
    }

    /** Control looper only. The timer requests fresh playback data, never an unconditional stop. */
    static final class PolicyWindow implements AutoCloseable {
        interface Start { void open(Plan plan) throws Exception; }

        private final Start start;
        private final Runnable stop, cancel;
        private final LongConsumer schedule;
        private Plan active;
        private Settings applied;
        private long deadline;

        PolicyWindow(Start start, Runnable stop, LongConsumer schedule, Runnable cancel) {
            this.start = start;
            this.stop = stop;
            this.schedule = schedule;
            this.cancel = cancel;
        }

        Plan update(Plan next, Settings settings, long now) throws Exception {
            // A changed selection must never keep a removed UID in the mix.
            if (active != null && next.state == State.STANDBY && settings.equals(applied)) {
                if (deadline == 0) {
                    deadline = now + STANDBY_DEBOUNCE_MS;
                    schedule.accept(STANDBY_DEBOUNCE_MS);
                }
                if (now < deadline) return active;
            }
            cancelDeadline();
            if (active != null && !active.uids.equals(next.uids)) close();
            if (next.state == State.RELAYING) {
                if (active == null) start.open(next);
                active = next;
                applied = settings;
            }
            return next;
        }

        private void cancelDeadline() {
            if (deadline == 0) return;
            deadline = 0;
            cancel.run();
        }

        @Override public void close() {
            cancelDeadline();
            active = null;
            applied = null;
            // Also release a partially opened route when start throws.
            stop.run();
        }
    }

    private void stopRelay() {
        PcmRelay current = relay;
        if (current == null) return;
        relay = null;
        try {
            current.close();
        } catch (IllegalStateException e) {
            releaseFailure = e;
            throw e;
        } finally {
            blocks += current.blocks;
            signalBlocks += current.signalBlocks;
            underruns += current.underruns();
        }
    }

    private void publish(Plan plan) {
        Bundle next = new Bundle();
        next.putString("state", plan.state.name());
        next.putString("guard", plan.guard);
        next.putString("error", error);
        next.putInt("device", device);
        next.putInt("spatialEnabled", -1);
        next.putInt("spatialCapable", -1);
        if (manager != null && Build.VERSION.SDK_INT >= 32) {
            try {
                Spatializer spatializer = manager.getSpatializer();
                next.putInt("spatialEnabled", spatializer.isEnabled() ? 1 : 0);
                next.putInt("spatialCapable", spatializer.canBeSpatialized(
                        AudioRoute.media(), AudioRoute.format()) ? 1 : 0);
            } catch (RuntimeException ignored) {
                // The route can still be used on systems without a spatializer service.
            }
        }
        next.putStringArray("packages", plan.packages.toArray(new String[0]));
        next.putInt("rate", relay == null ? 0 : PcmRelay.RATE);
        next.putBoolean("outputSleeping", relay != null && relay.outputSleeping);
        next.putLong("blocks", blocks + (relay == null ? 0 : relay.blocks));
        next.putLong("signalBlocks", signalBlocks + (relay == null ? 0 : relay.signalBlocks));
        next.putInt("underruns", underruns + (relay == null ? 0 : relay.underruns()));
        published = next;
    }

    private void fail(Throwable e) {
        if (e instanceof InvocationTargetException && e.getCause() != null) e = e.getCause();
        error = "E_AUDIO " + e;
        try {
            shutdown();
        } catch (IllegalStateException cleanup) {
            error = cleanup.toString();
        }
        publish(new Plan(State.ERROR, ""));
    }

    private void shutdown() {
        watching = false;
        handler.removeCallbacks(poll);
        try {
            policy.close();
        } finally {
            if (manager != null) {
                try { manager.unregisterAudioPlaybackCallback(playback); }
                catch (RuntimeException ignored) { }
                try { manager.unregisterAudioDeviceCallback(devices); }
                catch (RuntimeException ignored) { }
                if (removeModeListener != null) {
                    try { removeModeListener.run(); } catch (RuntimeException ignored) { }
                }
                manager = null;
            }
        }
        if (releaseFailure != null) throw releaseFailure;
    }

    @Override public synchronized void close() {
        if (!closed && handler != null) {
            closed = true;
            try {
                sync(() -> {
                    shutdown();
                    publish(new Plan(State.STOPPED, ""));
                });
            } finally {
                control.quitSafely();
            }
        }
        closed = true;
        if (releaseFailure != null) throw releaseFailure;
    }

    // A caller interruption cannot relinquish ownership of an in-flight registration/cleanup.
    private void sync(Runnable command) {
        FutureTask<Void> task = new FutureTask<>(command, null);
        if (!handler.post(task)) throw new IllegalStateException("E_ROUTING_LOOP");
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    task.get();
                    return;
                } catch (InterruptedException e) {
                    interrupted = true;
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof RuntimeException cause) throw cause;
                    throw new IllegalStateException("E_ROUTING_COMMAND", e.getCause());
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}

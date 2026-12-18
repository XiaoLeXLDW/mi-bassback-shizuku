package moe.xldw.bassback;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.provider.Settings.Global;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import moe.xldw.bassback.privilege.PrivilegeRuntime;
import moe.xldw.bassback.privilege.PrivilegeRuntime.BackendId;
import moe.xldw.bassback.privilege.PrivilegeRuntime.BackendSnapshot;
import moe.xldw.bassback.privilege.PrivilegeRuntime.Preference;
import moe.xldw.bassback.privilege.PrivilegeRuntime.ServiceSession;

/**
 * One controller per application process. Closing the activity or tile does not abandon a daemon.
 * Only the coordinator mutates session state. Business RPCs use a separate lane so an unresponsive
 * snapshot cannot prevent the bounded stop supervisor from removing the service.
 */
final class BackendController implements PrivilegeRuntime.Listener {
    @SuppressLint("StaticFieldLeak") // Application context only.
    private static BackendController instance;

    static synchronized BackendController get(Context context) {
        if (instance == null) instance = new BackendController(context.getApplicationContext());
        return instance;
    }

    private enum Phase { IDLE, AUTHORIZING, BINDING, CONFIGURING, STOPPING }

    private final Context app;
    private final SharedPreferences ledger;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler coordinator;
    private final Executor rpc = Executors.newSingleThreadExecutor();
    private final Set<Runnable> listeners = new LinkedHashSet<>();
    private final PrivilegeRuntime runtime;
    private final int boot;
    private volatile Bundle current = new Bundle();

    private Settings settings;
    private Phase phase = Phase.IDLE;
    private BackendSnapshot backend;
    private BackendId owner;
    private Binding binding;
    private ServiceEndpoint endpoint;
    private boolean stopping;
    private boolean bypass;
    private int requestId;
    private int operation;
    private boolean polling;
    private Bundle audio = new Bundle();
    private String error = "";

    private BackendController(Context context) {
        app = context;
        ledger = app.getSharedPreferences("backend_session", Context.MODE_PRIVATE);
        boot = Global.getInt(app.getContentResolver(), Global.BOOT_COUNT, -1);
        int previousBoot = ledger.getInt("boot", -1);
        if ((boot < 0 || previousBoot < 0 || boot == previousBoot) && ledger.contains("owner")) {
            owner = BackendId.valueOf(ledger.getString("owner", ""));
            stopping = ledger.getBoolean("stopping", false);
            bypass = ledger.getBoolean("bypass", false);
            current.putBoolean("running", true);
        }
        HandlerThread thread = new HandlerThread("BassBack-controller");
        thread.start();
        coordinator = new Handler(thread.getLooper());
        String token = ledger.getString("verification", UUID.randomUUID().toString());
        runtime = PrivilegeRuntime.create(app, coordinator, token);
        coordinator.post(() -> {
            ledger.edit().putString("verification", token).apply();
            settings = Settings.load(app);
            runtime.startObserving(this);
            reconcile();
        });
    }

    Bundle snapshot() { return new Bundle(current); }

    void addListener(Runnable listener) {
        if (listeners.add(listener) && listeners.size() == 1) main.post(tick);
    }

    void removeListener(Runnable listener) {
        listeners.remove(listener);
        if (listeners.isEmpty()) main.removeCallbacks(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (listeners.isEmpty()) return;
            coordinator.post(BackendController.this::poll);
            main.postDelayed(this, 500);
        }
    };

    void refresh() { coordinator.post(this::reconcile); }

    void start(boolean allowRequest) {
        coordinator.post(() -> {
            if (owner == null && idle()) connect(allowRequest);
        });
    }

    void stop() {
        coordinator.post(() -> {
            if (owner == null || phase == Phase.STOPPING) return;
            stopping = true;
            persist();
            if (endpoint != null && endpoint.binder == null && endpoint.session.cleanupBinder() == null
                    && owner == BackendId.SHIZUKU && idle()) {
                // An interrupted bind may have left a daemon without returning its Binder.
                // Rejoin the same tag for cleanup only. Never allow AUTO to select a new owner.
                ServiceSession previous = endpoint.session;
                endpoint = null;
                binding = null;
                rpc.execute(previous::detach);
                connect(true);
            } else if (endpoint != null) cleanup("");
            else if (binding == null && idle()) connect(true);
            else publish();
        });
    }

    void setBypass(boolean value) {
        coordinator.post(() -> {
            if (!idle() || stopping || endpoint == null) return;
            bypass = value;
            persist();
            sync(true, false);
        });
    }

    void update(Settings next) {
        coordinator.post(() -> {
            if (!idle() || stopping) { publish(); return; }
            if (owner != null && !next.backend.equals(settings.backend)) {
                fail("STOP_BEFORE_SWITCH");
                return;
            }
            next.save(app);
            settings = next;
            error = "";
            if (endpoint != null) sync(true, false);
            else reconcile();
        });
    }

    private boolean idle() { return phase == Phase.IDLE && !UserServiceStopper.hasPendingCalls(); }

    // Persist ownership BEFORE binding. A cold start may rejoin only this manager, and if the
    // previous process was stopping, it may only finish that stop. Reboot proves daemon death.
    private boolean persist() {
        SharedPreferences.Editor changes = ledger.edit().putInt("boot", boot)
                .putBoolean("stopping", stopping).putBoolean("bypass", bypass);
        if (owner == null) changes.remove("owner");
        else changes.putString("owner", owner.name());
        return changes.commit();
    }

    private void reconcile() {
        if (!idle()) return;
        if (endpoint != null) {
            if (stopping) publish();
            else poll();
            return;
        }
        if (binding != null) return;
        if (owner != null) connect(false);
        else {
            backend = runtime.choose(Preference.valueOf(settings.backend), null);
            if (backend != null && backend.authorized() &&
                    (error.equals("MANAGER_UNAVAILABLE") || error.equals("PERMISSION_DENIED"))) error = "";
            publish();
        }
    }

    private void connect(boolean allowRequest) {
        backend = runtime.choose(Preference.valueOf(settings.backend), owner);
        error = "";
        if (backend == null || !backend.available()) {
            fail("MANAGER_UNAVAILABLE");
        } else if (runtime.hasAmbiguousShizukuSource(backend.id())) {
            fail("SHIZUKU_SOURCE_AMBIGUOUS");
        } else if (!backend.authorized()) {
            if (!allowRequest) { fail("PERMISSION_DENIED"); return; }
            phase = Phase.AUTHORIZING;
            publish();
            int code = ++requestId;
            try {
                runtime.requestPermission(backend.id(), code);
                coordinator.postDelayed(() -> {
                    if (phase == Phase.AUTHORIZING && requestId == code) fail("PERMISSION_TIMEOUT");
                }, 30_000);
            } catch (Exception e) {
                fail("PERMISSION_DENIED");
            }
        } else {
            bind();
        }
    }

    @Override public void onAvailabilityChanged(BackendId id, boolean available) {
        coordinator.post(() -> {
            if (!available && id == owner && endpoint != null && !stopping) {
                cleanup("SERVICE_DISCONNECTED");
            } else reconcile();
        });
    }

    @Override public void onPermissionResult(BackendId id, int code, boolean allowed) {
        coordinator.post(() -> {
            if (phase != Phase.AUTHORIZING || code != requestId || backend.id() != id) return;
            backend = runtime.snapshot(id);
            if (runtime.hasAmbiguousShizukuSource(id)) fail("SHIZUKU_SOURCE_AMBIGUOUS");
            else if (allowed && backend.authorized()) bind();
            else fail("PERMISSION_DENIED");
        });
    }

    private void bind() {
        BackendId target = backend.id();
        boolean fresh = owner == null;
        owner = target;
        if (!persist()) {
            if (fresh) owner = null;
            fail("SESSION_STORAGE_ERROR");
            return;
        }
        phase = Phase.BINDING;
        publish();
        Binding attempt = new Binding();
        binding = attempt;
        rpc.execute(() -> {
            try {
                runtime.bind(target, attempt);
            } catch (RuntimeException e) {
                coordinator.post(() -> {
                    if (binding != attempt || endpoint != null) return;
                    binding = null;
                    if (fresh) release();
                    fail("BIND_FAILED · " + e.getClass().getSimpleName());
                });
            }
        });
        coordinator.postDelayed(() -> {
            if (binding == attempt && phase == Phase.BINDING) attempt.failed("BIND_TIMEOUT");
        }, 8_000);
    }

    // All service callbacks are dispatched by the adapters directly onto the coordinator.
    private final class Binding implements PrivilegeRuntime.ServiceCallback {
        ServiceSession session;

        @Override public void onBindingPrepared(ServiceSession source) {
            if (binding != this) return;
            session = source;
            if (phase == Phase.IDLE && stopping && endpoint == null) failed("BIND_TIMEOUT");
        }

        @Override public void onServiceConnected(ServiceSession source, IBinder binder) {
            if (binding != this) return;
            if (binder == null) { onServiceStartFailed(source, -1, "null binder"); return; }
            if (endpoint != null && endpoint.binder != null) {
                if (endpoint.binder != binder) cleanup("SERVICE_REPLACED");
                return;
            }
            session = source;
            ServiceEndpoint candidate = new ServiceEndpoint(source, binder, IBassBackService.Stub.asInterface(binder));
            endpoint = candidate;
            try {
                binder.linkToDeath(() -> coordinator.post(() -> died(candidate)), 0);
            } catch (RemoteException e) {
                died(candidate);
                return;
            }
            if (stopping && UserServiceStopper.hasPendingCalls()) { publish(); return; }
            sync(true, true);
        }

        @Override public void onCleanupRequired(ServiceSession source, IBinder binder, String reason) {
            if (binding != this) return;
            session = source;
            endpoint = new ServiceEndpoint(source, binder, null);
            cleanup("SERVICE_IDENTITY_REJECTED");
        }

        @Override public void onServiceDisconnected(ServiceSession source) {
            if (binding != this) return;
            if (endpoint != null && endpoint.binder != null && !endpoint.binder.isBinderAlive()) {
                died(endpoint);
            } else if (!stopping) {
                failed("SERVICE_DISCONNECTED");
            }
        }

        @Override public void onServiceStartFailed(ServiceSession source, int code, String message) {
            if (binding != this) return;
            session = source;
            failed("BIND_FAILED · " + code);
        }

        void failed(String reason) {
            if (session == null) {
                stopping = true;
                persist();
                fail("STOP_UNCONFIRMED · " + reason);
                return;
            }
            if (endpoint == null) endpoint = new ServiceEndpoint(session, session.cleanupBinder(), null);
            cleanup(reason);
        }
    }

    private void poll() {
        if (endpoint != null && idle() && !polling && !stopping) sync(false, false);
    }

    private void sync(boolean configure, boolean verify) {
        ServiceEndpoint candidate = endpoint;
        int ticket = ++operation;
        polling = true;
        if (configure) {
            phase = Phase.CONFIGURING;
            publish();
        }
        Bundle args = configure ? settings.toBundle() : null;
        boolean direct = bypass;
        boolean stopOnly = stopping;
        rpc.execute(() -> {
            try {
                boolean accepted = !verify || candidate.verify();
                Bundle result = accepted && !stopOnly ? candidate.sync(args, direct) : null;
                coordinator.post(() -> {
                    if (operation != ticket || candidate != endpoint) return;
                    if (!accepted) cleanup("PROTOCOL_MISMATCH");
                    else if (stopping) cleanup("");
                    else if (result == null) cleanup("EMPTY_SNAPSHOT");
                    else if ("STOPPED".equals(result.getString("state"))) cleanup("SERVICE_RETIRED");
                    else {
                        polling = false;
                        phase = Phase.IDLE;
                        audio = result;
                        error = "";
                        publish();
                    }
                });
            } catch (RemoteException | RuntimeException e) {
                coordinator.post(() -> {
                    if (operation == ticket && candidate == endpoint) cleanup("SERVICE_DISCONNECTED");
                });
            }
        });
        coordinator.postDelayed(() -> {
            if (operation == ticket && polling && endpoint == candidate) cleanup("SERVICE_TIMEOUT");
        }, 6_000);
    }

    private void cleanup(String reason) {
        ++operation;
        polling = false;
        phase = Phase.STOPPING;
        stopping = true;
        persist();
        publish();
        ServiceEndpoint captured = endpoint;
        UserServiceStopper.Result result = UserServiceStopper.stop(captured, captured.session::remove);
        if (result.stopped) {
            release();
            fail(reason);
        } else {
            fail("STOP_UNCONFIRMED" + (reason.isEmpty() ? "" : " · " + reason));
        }
    }

    private void died(ServiceEndpoint dead) {
        if (endpoint != dead) return;
        if (UserServiceStopper.hasPendingCalls()) {
            coordinator.postDelayed(() -> died(dead), 500);
            return;
        }
        IBinder replacement = dead.session.cleanupBinder();
        if (replacement != null && replacement != dead.binder && replacement.isBinderAlive()) {
            cleanup("SERVICE_REPLACED");
            return;
        }
        boolean expected = stopping;
        release();
        fail(expected ? "" : "SERVICE_DISCONNECTED");
    }

    private void release() {
        ++operation;
        polling = false;
        if (endpoint != null) {
            endpoint.session.onStopConfirmed();
            rpc.execute(endpoint.session::detach);
        }
        endpoint = null;
        binding = null;
        owner = null;
        stopping = false;
        bypass = false;
        audio = new Bundle();
        persist();
    }

    private void fail(String reason) {
        phase = Phase.IDLE;
        error = reason;
        publish();
    }

    private void publish() {
        Bundle result = new Bundle(audio);
        if (!result.containsKey("state")) result.putString("state", "STOPPED");
        if (!error.isEmpty()) {
            result.putString("state", "ERROR");
            result.putString("error", error);
        }
        if (backend != null) {
            result.putString("backend", backend.id().name());
            if (!result.containsKey("uid")) result.putInt("uid", backend.serverUid());
        }
        result.putBoolean("running", owner != null);
        result.putBoolean("busy", phase != Phase.IDLE);
        result.putBoolean("needsPermission", endpoint == null &&
                (backend == null || !backend.authorized() || !backend.available()));
        current = result;
        main.post(() -> {
            for (Runnable listener : listeners.toArray(new Runnable[0])) listener.run();
        });
    }
}

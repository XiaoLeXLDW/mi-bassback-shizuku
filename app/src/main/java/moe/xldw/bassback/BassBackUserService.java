package moe.xldw.bassback;

import android.content.Context;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

import moe.xldw.bassback.audio.PrivilegedAudioContext;
import moe.xldw.bassback.audio.RelayEngine;

/** A single-use daemon. Both managers may instantiate it without an Android application. */
public final class BassBackUserService extends IBassBackService.Stub {
    private Context context;
    private int ownerUid = -1;
    private RelayEngine engine;
    private Settings current;
    private boolean bypass;
    private boolean retired;
    private String failure = "";

    public BassBackUserService() { this(null); }

    public BassBackUserService(Context context) {
        this.context = context;
        Runtime.getRuntime().addShutdownHook(new Thread(this::retire, "BassBack-shutdown"));
    }

    @Override public int getProtocolVersion() { return ServiceIdentity.PROTOCOL_VERSION; }
    @Override public int getServiceGeneration() { return ServiceIdentity.USER_SERVICE_GENERATION; }

    // The caller UID comes from Binder, never from configurable fields sent over the wire.
    // Resolve it once and pin it, including the Android user/profile component.
    private void requireApp(int uid) {
        if (ownerUid < 0) {
            try {
                if (context == null) context = PrivilegedAudioContext.systemContext();
                String[] names = context.getPackageManager().getPackagesForUid(uid);
                if (uid >= Process.FIRST_APPLICATION_UID && names != null && names.length == 1
                        && BuildConfig.APPLICATION_ID.equals(names[0])) ownerUid = uid;
            } catch (Exception e) {
                throw new SecurityException("E_CALLER_LOOKUP", e);
            }
        }
        if (uid < Process.FIRST_APPLICATION_UID || ownerUid != uid) {
            throw new SecurityException("E_CALLER_IDENTITY");
        }
    }

    @Override public synchronized Bundle configure(Bundle data, boolean direct) {
        int caller = Binder.getCallingUid();
        long token = Binder.clearCallingIdentity();
        try {
            requireApp(caller);
            if (retired) return report();
            try {
                Settings next = Settings.fromBundle(data);
                if (engine == null) engine = new RelayEngine(ownerUid, context);
                if (!next.equals(current) || bypass != direct) {
                    engine.apply(next, direct);
                    current = next;
                    bypass = direct;
                }
            } catch (Exception | LinkageError error) {
                failure = "E_SETUP " + error;
                retire();
            }
            return report();
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    @Override public synchronized Bundle snapshot() {
        requireApp(Binder.getCallingUid());
        return report();
    }

    private Bundle report() {
        Bundle result = engine == null ? new Bundle() : new Bundle(engine.snapshot());
        if (engine == null) result.putString("state", "STOPPED");
        if (!failure.isEmpty()) {
            result.putString("state", "ERROR");
            result.putString("error", failure);
        }
        result.putBoolean("bypass", bypass);
        result.putInt("uid", Process.myUid());
        return result;
    }

    // Removal and the reserved destroy transaction may originate from the privileged manager.
    @Override public synchronized String disable() {
        int caller = Binder.getCallingUid();
        long token = Binder.clearCallingIdentity();
        try {
            if (caller != 0 && caller != 2000) requireApp(caller);
            retire();
            return failure.isEmpty() ? "STOPPED" : "错误 " + failure;
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private synchronized void retire() {
        retired = true; // Refuse even a configure RPC queued before disable but delivered later.
        bypass = false;
        if (engine == null) return;
        try {
            engine.close();
            engine = null;
        } catch (RuntimeException | LinkageError error) {
            failure = "E_RELEASE " + error;
            // Retain the reference so destroy and the VM shutdown hook can retry cleanup.
        }
    }

    @Override public void destroy() {
        disable();
        // Never hold this monitor across exit: the shutdown hook needs it too.
        System.exit(0);
    }
}

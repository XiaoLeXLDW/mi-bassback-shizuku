package moe.xldw.bassback.privilege;

import android.content.Context;
import android.os.Handler;
import android.os.IBinder;

import java.util.EnumMap;
import java.util.Map;

import moe.xldw.bassback.BassBackUserService;
import moe.xldw.bassback.ServiceIdentity;

/**
 * Owns the seam between the UI lifecycle and the supported privilege managers.
 * A {@link ServiceSession} captures the adapter that created it, so removal can
 * never be accidentally routed through another backend.
 */
public final class PrivilegeRuntime implements AutoCloseable {
    public enum BackendId { STELLAR, SHIZUKU }

    public enum Preference { AUTO, STELLAR, SHIZUKU }

    public record BackendSnapshot(BackendId id, boolean available, boolean authorized,
            boolean permissionRationale, int serverUid, int serverVersion) { }

    public interface Listener {
        void onAvailabilityChanged(BackendId backendId, boolean available);

        void onPermissionResult(BackendId backendId, int requestCode, boolean allowed);
    }

    public interface ServiceCallback {
        default void onBindingPrepared(ServiceSession session) { }

        default void onCleanupRequired(ServiceSession session, IBinder binder, String message) {
            onServiceStartFailed(session, -2, message);
        }

        void onServiceConnected(ServiceSession session, IBinder binder);

        void onServiceDisconnected(ServiceSession session);

        void onServiceStartFailed(ServiceSession session, int errorCode, String message);
    }

    public interface ServiceSession {
        default IBinder cleanupBinder() { return null; }

        default boolean allowsServiceCommands(IBinder candidate) { return true; }

        /** Retain cleanup ownership while rejecting the operation's exact captured Binder. */
        void rejectServiceCommands(IBinder rejected);

        default void onStopConfirmed() { }

        BackendId backendId();

        void remove() throws Exception;

        void detach();

        boolean isCurrent();
    }

    interface BackendAdapter {
        BackendId id();

        BackendSnapshot snapshot();

        default boolean publishesCompatibilityBinder() { return true; }
        default boolean isSui() { return false; }

        void startObserving(Listener listener);

        void stopObserving();

        void requestPermission(int requestCode) throws Exception;

        ServiceSession bind(ServiceCallback callback);
    }

    private final Map<BackendId, BackendAdapter> adapters = new EnumMap<>(BackendId.class);
    private boolean observing;

    public static PrivilegeRuntime create(Context context, Handler callbackHandler,
            String stellarVerificationToken) {
        Context appContext = context.getApplicationContext();
        return new PrivilegeRuntime(
                new StellarBackendAdapter(
                        callbackHandler,
                        BassBackUserService.class,
                        ServiceIdentity.STELLAR_PROCESS_SUFFIX,
                        ServiceIdentity.USER_SERVICE_GENERATION,
                        stellarVerificationToken
                ),
                new ShizukuBackendAdapter(
                        appContext,
                        callbackHandler,
                        BassBackUserService.class,
                        ServiceIdentity.SHIZUKU_PROCESS_SUFFIX,
                        ServiceIdentity.SHIZUKU_SERVICE_TAG,
                        ServiceIdentity.USER_SERVICE_GENERATION
                )
        );
    }

    PrivilegeRuntime(BackendAdapter... configuredAdapters) {
        for (BackendAdapter adapter : configuredAdapters) {
            BackendAdapter previous = adapters.put(adapter.id(), adapter);
            if (previous != null) {
                throw new IllegalArgumentException("Duplicate backend " + adapter.id());
            }
        }
    }

    public void startObserving(Listener listener) {
        if (observing) throw new IllegalStateException("PrivilegeRuntime is already observing");
        observing = true;
        for (BackendAdapter adapter : adapters.values()) {
            adapter.startObserving(listener);
        }
    }

    /**
     * Resolves a backend exactly once for an operation. A pinned backend always
     * wins, even while unavailable, so a running session never silently changes owner.
     */
    public BackendSnapshot choose(Preference preference, BackendId pinnedBackend) {
        if (pinnedBackend != null) return snapshot(pinnedBackend);
        BackendId explicit = preference == Preference.AUTO ? null : BackendId.valueOf(preference.name());
        if (explicit != null) return snapshot(explicit);

        // Stellar can also publish a Shizuku-compatible Binder. Prefer its native
        // adapter when both are visible so the proven token-based stop path is kept.
        BackendSnapshot stellar = snapshot(BackendId.STELLAR);
        if (stellar.available()) return stellar;
        BackendSnapshot shizuku = snapshot(BackendId.SHIZUKU);
        return shizuku.available() ? shizuku : null;
    }

    public BackendSnapshot snapshot(BackendId backendId) {
        BackendAdapter adapter = requireAdapter(backendId);
        try {
            return adapter.snapshot();
        } catch (RuntimeException error) {
            return new BackendSnapshot(backendId, false, false, false, -1, -1);
        }
    }

    /**
     * The Shizuku compatibility Binder exposed by Stellar and the official
     * Shizuku Binder share one process-wide static slot in Shizuku API. When
     * Stellar's native Binder is also alive, that slot has no trustworthy
     * provider identity unless Sui is in use or Stellar confirms that its
     * compatibility provider is disabled.
     */
    public boolean hasAmbiguousShizukuSource(BackendId backendId) {
        return backendId == BackendId.SHIZUKU && snapshot(BackendId.STELLAR).available()
                && !requireAdapter(BackendId.SHIZUKU).isSui()
                && requireAdapter(BackendId.STELLAR).publishesCompatibilityBinder();
    }

    public void requestPermission(BackendId backendId, int requestCode) throws Exception {
        requireAdapter(backendId).requestPermission(requestCode);
    }

    public ServiceSession bind(BackendId backendId, ServiceCallback callback) {
        return requireAdapter(backendId).bind(callback);
    }

    @Override
    public void close() {
        if (!observing) return;
        observing = false;
        for (BackendAdapter adapter : adapters.values()) {
            adapter.stopObserving();
        }
    }

    private BackendAdapter requireAdapter(BackendId backendId) {
        BackendAdapter adapter = adapters.get(backendId);
        if (adapter == null) throw new IllegalArgumentException("Unknown backend " + backendId);
        return adapter;
    }
}

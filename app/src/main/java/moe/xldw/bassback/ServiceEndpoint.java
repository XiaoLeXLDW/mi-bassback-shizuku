package moe.xldw.bassback;

import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;

import moe.xldw.bassback.privilege.PrivilegeRuntime.ServiceSession;

/** Immutable transport identity. A failed or interrupted handshake permits manager removal only. */
final class ServiceEndpoint implements UserServiceStopper.Endpoint {
    final ServiceSession session;
    final IBinder binder;
    private final IBassBackService service;
    private volatile boolean verified;
    private volatile boolean closing;

    ServiceEndpoint(ServiceSession session, IBinder binder, IBassBackService service) {
        this.session = session;
        this.binder = binder;
        this.service = service;
    }

    boolean verify() throws RemoteException {
        if (closing || !trusted() || !session.isCurrent()) return false;
        if (service.getProtocolVersion() != ServiceIdentity.PROTOCOL_VERSION
                || service.getServiceGeneration() != ServiceIdentity.USER_SERVICE_GENERATION) {
            session.rejectServiceCommands(binder);
            return false;
        }
        verified = !closing && trusted() && session.isCurrent();
        return verified;
    }

    private boolean trusted() {
        return binder != null && service != null && service.asBinder() == binder
                && session.allowsServiceCommands(binder);
    }

    Bundle sync(Bundle settings, boolean bypass) throws RemoteException {
        if (closing || !verified || !trusted() || !session.isCurrent()) {
            throw new IllegalStateException("SERVICE_DISCONNECTED");
        }
        return settings == null ? service.snapshot() : service.configure(settings, bypass);
    }

    @Override public String disable() throws RemoteException {
        closing = true;
        return verified && trusted() ? service.disable() : "Manager removal only";
    }

    @Override public void destroy() throws RemoteException {
        if (verified && trusted()) UserServiceBinderHelper.destroy(binder);
    }

    @Override public boolean isAlive() {
        IBinder observed = session.cleanupBinder();
        // Missing evidence is not death. Check both if the transport changed during removal.
        return (binder == null && observed == null)
                || (binder != null && UserServiceBinderHelper.isAlive(binder))
                || (observed != null && observed != binder && UserServiceBinderHelper.isAlive(observed));
    }
}

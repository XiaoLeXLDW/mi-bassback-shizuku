package moe.xldw.bassback;

import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import moe.xldw.bassback.privilege.PrivilegeRuntime;

import static org.junit.Assert.*;

public final class ServiceEndpointTest {
    private static IBinder binder(AtomicBoolean alive) {
        return (IBinder) Proxy.newProxyInstance(IBinder.class.getClassLoader(),
                new Class<?>[]{IBinder.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isBinderAlive":
                        case "pingBinder":
                            return alive.get();
                        default:
                            throw new AssertionError("Unexpected binder call: " + method.getName());
                    }
                });
    }

    private static final class Fake implements PrivilegeRuntime.ServiceSession, IBassBackService {
        final AtomicBoolean alive = new AtomicBoolean(true);
        final IBinder binder = binder(alive);
        final List<String> calls = new ArrayList<>();
        final ServiceEndpoint endpoint = new ServiceEndpoint(this, binder, this);
        int protocol = ServiceIdentity.PROTOCOL_VERSION;
        int generation = ServiceIdentity.USER_SERVICE_GENERATION;
        IBinder pendingCleanup;
        boolean rejected;
        CountDownLatch entered;
        CountDownLatch release;
        @Override public IBinder asBinder() { return binder; }
        @Override public Bundle configure(Bundle params, boolean direct) {
            calls.add("configure " + direct);
            return params;
        }
        @Override public Bundle snapshot() { calls.add("snapshot"); return null; }
        @Override public String disable() { calls.add("disable"); return ""; }
        @Override public int getProtocolVersion() { calls.add("protocol"); return protocol; }
        @Override public int getServiceGeneration() throws RemoteException {
            calls.add("generation");
            if (entered != null) {
                entered.countDown();
                try {
                    if (!release.await(2, TimeUnit.SECONDS)) throw new AssertionError("timeout");
                } catch (InterruptedException e) {
                    throw new RemoteException("interrupted");
                }
            }
            return generation;
        }
        @Override public void destroy() { throw new AssertionError("unexpected destroy"); }
        @Override public IBinder cleanupBinder() { return pendingCleanup; }
        @Override public boolean allowsServiceCommands(IBinder candidate) { return !rejected; }
        @Override public void rejectServiceCommands(IBinder candidate) {
            assertSame(binder, candidate);
            rejected = true;
        }
        @Override public PrivilegeRuntime.BackendId backendId() {
            return PrivilegeRuntime.BackendId.STELLAR;
        }
        @Override public void remove() { calls.add("remove"); alive.set(false); }
        @Override public void detach() { }
        @Override public boolean isCurrent() { return alive.get(); }
    }

    @Test public void validVersionAndGenerationGateEveryBusinessCall() throws Exception {
        Fake f = new Fake();
        assertThrows(IllegalStateException.class, () -> f.endpoint.sync(null, false));
        assertTrue(f.endpoint.verify());
        f.endpoint.sync(new Bundle(), true);
        f.endpoint.sync(null, false);
        assertTrue(UserServiceStopper.stop(f.endpoint, f::remove).stopped);
        assertEquals(Arrays.asList("protocol", "generation", "configure true", "snapshot",
                "disable", "remove"), f.calls);
    }

    @Test public void wrongProtocolDoesNotProbeAnIncompatibleGenerationTransaction() throws Exception {
        Fake f = new Fake();
        f.protocol++;
        assertFalse(f.endpoint.verify());
        assertTrue(f.rejected);
        assertTrue(UserServiceStopper.stop(f.endpoint, f::remove).stopped);
        assertEquals(Arrays.asList("protocol", "remove"), f.calls);
    }

    @Test public void disabledEndpointCannotApplyQueuedConfigurationEvenBeforeDeath() throws Exception {
        Fake f = new Fake();
        assertTrue(f.endpoint.verify());
        f.endpoint.disable();
        assertFalse(f.endpoint.verify());
        assertThrows(IllegalStateException.class, () -> f.endpoint.sync(new Bundle(), false));
        assertEquals(Arrays.asList("protocol", "generation", "disable"), f.calls);
    }

    @Test public void wrongGenerationPermitsManagerCleanupOnly() throws Exception {
        Fake f = new Fake();
        f.generation++;
        assertFalse(f.endpoint.verify());
        assertTrue(f.rejected);
        assertThrows(IllegalStateException.class, () -> f.endpoint.sync(new Bundle(), false));
        f.endpoint.destroy();
        assertTrue(UserServiceStopper.stop(f.endpoint, f::remove).stopped);
        assertEquals(Arrays.asList("protocol", "generation", "remove"), f.calls);
    }

    @Test public void reconnectRejectsTheOldDaemonThatParkedSilentPlayers() throws Exception {
        Fake old = new Fake();
        old.generation = 1;
        assertFalse(old.endpoint.verify());
        assertThrows(IllegalStateException.class, () -> old.endpoint.sync(new Bundle(), false));
        assertTrue(UserServiceStopper.stop(old.endpoint, old::remove).stopped);
        assertEquals(Arrays.asList("protocol", "generation", "remove"), old.calls);
    }

    @Test public void upgradeRetiresGenerationTwoBeforeSync() throws Exception {
        assertEquals(3, ServiceIdentity.USER_SERVICE_GENERATION);
        Fake old = new Fake();
        old.generation = 2;
        assertFalse(old.endpoint.verify());
        assertThrows(IllegalStateException.class, () -> old.endpoint.sync(new Bundle(), false));
        assertTrue(UserServiceStopper.stop(old.endpoint, old::remove).stopped);
        assertEquals(Arrays.asList("protocol", "generation", "remove"), old.calls);
    }

    @Test public void endpointCannotUseVerificationForAnotherBinder() throws Exception {
        Fake f = new Fake();
        ServiceEndpoint foreign = new ServiceEndpoint(f, binder(new AtomicBoolean(true)), f);
        assertFalse(foreign.verify());
        foreign.disable();
        foreign.destroy();
        assertTrue(f.calls.isEmpty());
    }

    @Test public void rejectedTokenEvenAfterHandshakePreventsBusinessRpc() throws Exception {
        Fake f = new Fake();
        assertTrue(f.endpoint.verify());
        f.rejected = true;
        f.endpoint.disable();
        f.endpoint.destroy();
        assertThrows(IllegalStateException.class, () -> f.endpoint.sync(null, false));
        assertEquals(Arrays.asList("protocol", "generation"), f.calls);
    }

    @Test public void missingOrReplacedBinderIsNotProofOfDeath() {
        Fake f = new Fake();
        assertTrue(new ServiceEndpoint(f, null, null).isAlive());
        f.pendingCleanup = binder(new AtomicBoolean(true));
        f.alive.set(false);
        assertTrue(f.endpoint.isAlive());
        f.pendingCleanup = binder(new AtomicBoolean(false));
        assertFalse(f.endpoint.isAlive());
    }

    @Test public void stalledHandshakeCannotBlockManagerStopOrAdmitDisable() throws Exception {
        Fake f = new Fake();
        f.entered = new CountDownLatch(1);
        f.release = new CountDownLatch(1);
        java.util.concurrent.FutureTask<Boolean> check = new java.util.concurrent.FutureTask<>(f.endpoint::verify);
        new Thread(check).start();
        try {
            assertTrue(f.entered.await(1, TimeUnit.SECONDS));
            assertTrue(UserServiceStopper.stop(f.endpoint, f::remove).stopped);
        } finally {
            f.release.countDown();
        }
        assertFalse(check.get(1, TimeUnit.SECONDS));
        assertEquals(Arrays.asList("protocol", "generation", "remove"), f.calls);
    }
}

package moe.xldw.bassback;

import android.content.Context;
import android.os.Binder;
import android.os.Bundle;
import moe.xldw.bassback.audio.RelayEngine;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Set;
import java.util.concurrent.FutureTask;

import static org.junit.Assert.*;

public final class BassBackUserServiceTest {
    private final BassBackUserService service = new BassBackUserService();
    private final Settings settings = new Settings("STELLAR", "GLOBAL_UNSPATIALIZED",
            Set.of("com.xingin.xhs"), Set.of("com.test.game"), false);

    @Before public void reset() {
        RelayEngine.created = RelayEngine.applied = RelayEngine.closed = 0;
        RelayEngine.failApply = RelayEngine.failClose = false;
        Binder.restoreCallingIdentity(10510);
    }

    @After public void stop() {
        RelayEngine.failClose = false;
        Binder.restoreCallingIdentity(2000);
        service.disable();
    }

    @Test public void reconnectIsIdempotentAndBypassDoesNotRebind() {
        assertEquals(settings, Settings.fromBundle(settings.toBundle()));
        assertEquals("STOPPED", service.snapshot().getString("state"));
        service.configure(settings.toBundle(), false);
        service.configure(settings.toBundle(), false);
        assertEquals(1, RelayEngine.applied);
        Bundle result = service.configure(settings.toBundle(), true);
        assertEquals(2000, result.getInt("uid"));
        assertEquals("BYPASSED", result.getString("state"));
        assertTrue(result.getBoolean("bypass", false));
        result.putString("state", "ERROR");
        assertEquals("BYPASSED", service.snapshot().getString("state"));
        assertEquals(1, RelayEngine.created);
        assertEquals(2, RelayEngine.applied);
        assertEquals(10510, Binder.getCallingUid());
    }

    @Test public void untrustedAndSharedUidsCannotConfigureOrObserve() {
        Binder.restoreCallingIdentity(10337);
        assertThrows(SecurityException.class, () -> service.configure(settings.toBundle(), false));
        assertEquals(10337, Binder.getCallingUid());
        assertThrows(SecurityException.class, service::snapshot);
        assertThrows(SecurityException.class, service::disable);
        Binder.restoreCallingIdentity(10510);
        Context context = new Context();
        context.packages = new String[]{"moe.xldw.bassback", "another.app"};
        BassBackUserService shared = new BassBackUserService(context);
        assertThrows(SecurityException.class, () -> shared.configure(settings.toBundle(), false));
        assertEquals(0, RelayEngine.created);
    }

    @Test public void queuedConfigureCannotReopenAfterStop() throws Exception {
        service.configure(settings.toBundle(), false);
        FutureTask<Bundle> late = new FutureTask<>(() -> service.configure(settings.toBundle(), false));
        service.disable();
        service.disable();
        new Thread(late).start();
        assertEquals("STOPPED", late.get(2, java.util.concurrent.TimeUnit.SECONDS).getString("state"));
        assertEquals(1, RelayEngine.created);
        assertEquals(1, RelayEngine.closed);
    }

    @Test public void failedSetupClosesEngineAndRemainsVisible() {
        RelayEngine.failApply = true;
        Bundle result = service.configure(settings.toBundle(), false);
        assertEquals("ERROR", result.getString("state"));
        assertTrue(service.snapshot().getString("error").contains("E_PERMISSION"));
        assertEquals(1, RelayEngine.closed);
        assertEquals(10510, Binder.getCallingUid());
    }

    @Test public void missingExclusionsNeverEnableGlobalCapture() {
        service.configure(settings.toBundle(), false);
        Bundle broken = settings.toBundle();
        broken.putStringArray("excluded", null);
        assertEquals("ERROR", service.configure(broken, false).getString("state"));
        assertEquals(1, RelayEngine.applied);
        assertEquals(1, RelayEngine.closed);
    }

    @Test public void unconfirmedReleaseIsTerminalEvenForPrivilegedStop() {
        service.configure(settings.toBundle(), false);
        RelayEngine.failClose = true;
        Binder.restoreCallingIdentity(0);
        assertTrue(service.disable().contains("E_RELEASE"));
        Binder.restoreCallingIdentity(10510);
        assertEquals("ERROR", service.configure(settings.toBundle(), true).getString("state"));
        assertEquals(1, RelayEngine.applied);
    }
}

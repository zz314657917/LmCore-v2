package cc.mcstory.lmcore.waterfallbridge;

import org.junit.Test;

import java.lang.reflect.Modifier;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ProxyTransferCoordinatorTest {
    private static final UUID PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000123");

    @Test
    public void listenerClassIsPublicForWaterfallEventDispatch() {
        assertTrue(Modifier.isPublic(ProxyTransferCoordinator.class.getModifiers()));
    }

    @Test
    public void targetConnectionCompletesSuccessAndIgnoresLaterTimeout() throws Exception {
        ProxyTransferCoordinator.PendingRoute pending = pending();

        assertFalse(pending.connected("cell-03"));
        assertTrue(pending.connected("cell-02"));
        assertFalse(pending.connectTimedOut());

        ProxyTransferCoordinator.RouteResult result = pending.result().get(1L, TimeUnit.SECONDS);
        assertTrue(result.isSuccess());
        assertEquals("OK", result.getCode());
    }

    @Test
    public void connectTimeoutWinsOverLateTargetConnection() throws Exception {
        ProxyTransferCoordinator.PendingRoute pending = pending();

        assertTrue(pending.connectTimedOut());
        assertFalse(pending.connected("cell-02"));

        ProxyTransferCoordinator.RouteResult result = pending.result().get(1L, TimeUnit.SECONDS);
        assertFalse(result.isSuccess());
        assertEquals("CONNECT_TIMEOUT", result.getCode());
    }

    @Test
    public void playerDisconnectWinsOverLateTargetConnection() throws Exception {
        ProxyTransferCoordinator.PendingRoute pending = pending();

        assertTrue(pending.playerDisconnected());
        assertFalse(pending.connected("cell-02"));

        ProxyTransferCoordinator.RouteResult result = pending.result().get(1L, TimeUnit.SECONDS);
        assertFalse(result.isSuccess());
        assertEquals("PLAYER_OFFLINE", result.getCode());
    }

    @Test
    public void probeTimeoutCannotBeReplacedByConnectFailure() throws Exception {
        ProxyTransferCoordinator.PendingRoute pending = pending();

        assertTrue(pending.probeTimedOut());
        assertFalse(pending.connectFailed("connection refused"));

        ProxyTransferCoordinator.RouteResult result = pending.result().get(1L, TimeUnit.SECONDS);
        assertFalse(result.isSuccess());
        assertEquals("TARGET_UNAVAILABLE", result.getCode());
    }

    private ProxyTransferCoordinator.PendingRoute pending() {
        return new ProxyTransferCoordinator.PendingRoute(PLAYER_ID, "cell-02");
    }
}

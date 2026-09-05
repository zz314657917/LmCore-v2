package cc.mcstory.lmcore.waterfallbridge;

import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.connection.Server;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class PlayerStateTransferBarrierTest {
    private static final String SHARED_SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    public void shouldInterceptOnlyRealCrossServerTransfers() {
        PlayerStateTransferBarrier barrier = new PlayerStateTransferBarrier(null, config());
        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000123");
        try {
            assertFalse(barrier.shouldIntercept(playerId, "survival-1", "survival-1"));
            assertFalse(barrier.shouldIntercept(null, "survival-1", "survival-2"));
            assertTrue(barrier.shouldIntercept(playerId, "survival-1", "survival-2"));
        } finally {
            barrier.shutdown();
        }
    }

    @Test
    public void bypassIsConsumedForOneReconnectOnly() {
        PlayerStateTransferBarrier barrier = new PlayerStateTransferBarrier(null, config());
        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000123");
        try {
            barrier.markBypass(playerId, "survival-2");

            assertFalse(barrier.shouldIntercept(playerId, "survival-1", "survival-2"));
            assertTrue(barrier.shouldIntercept(playerId, "survival-1", "survival-2"));
        } finally {
            barrier.shutdown();
        }
    }

    @Test
    public void transferResultResponseIsDecoded() throws Exception {
        byte[] payload = PlayerStateTransferMessages.writePrepareResult(
                "request-1",
                "00000000-0000-0000-0000-000000000123",
                false,
                "TIMEOUT",
                "source did not respond",
                SHARED_SECRET
        );

        PlayerStateTransferMessages.PrepareTransferResult result =
                PlayerStateTransferMessages.readPrepareResult(payload, SHARED_SECRET);

        assertEquals("request-1", result.requestId());
        assertEquals("00000000-0000-0000-0000-000000000123", result.playerUuid());
        assertFalse(result.success());
        assertEquals("TIMEOUT", result.code());
        assertEquals("source did not respond", result.message());
        assertTrue(PlayerStateTransferMessages.DEFAULT_CHANNEL.length() <= 20);
        assertTrue(PlayerStateTransferMessages.DEFAULT_CHANNEL.contains(":"));
    }

    @Test
    public void transferResultRejectsWrongSharedSecret() throws Exception {
        byte[] payload = PlayerStateTransferMessages.writePrepareResult(
                "request-1",
                "00000000-0000-0000-0000-000000000123",
                true,
                "OK",
                "released",
                SHARED_SECRET
        );

        assertThrows(IOException.class, () -> PlayerStateTransferMessages.readPrepareResult(
                payload,
                "abcdef0123456789abcdef0123456789"
        ));
    }

    @Test
    public void transferResultSignatureMatchesBukkitTestVector() throws Exception {
        assertEquals(
                "109c00612e6f026687cdd7cf37cc10f60de1501e7859d5320d8978694c6379fc",
                PlayerStateTransferMessages.prepareResultAuthToken(
                        SHARED_SECRET,
                        "request-1",
                        "00000000-0000-0000-0000-000000000123",
                        true,
                        "OK",
                        "released",
                        123456789L
                )
        );
    }

    @Test
    public void transferResultSourceMustMatchPendingSource() {
        PlayerStateTransferBarrier barrier = new PlayerStateTransferBarrier(null, config());
        try {
            assertTrue(barrier.isExpectedSource("survival-1", fakeServer("survival-1")));
            assertFalse(barrier.isExpectedSource("survival-1", fakeServer("survival-2")));
            assertFalse(barrier.isExpectedSource("survival-1", null));
        } finally {
            barrier.shutdown();
        }
    }

    @Test
    public void transferRequestRequiresSharedSecret() throws Exception {
        assertThrows(IOException.class, () -> PlayerStateTransferMessages.writePrepareRequest(
                "request-1",
                "00000000-0000-0000-0000-000000000123",
                "Steve",
                "survival-1",
                "survival-2",
                5000,
                ""
        ));
        assertTrue(PlayerStateTransferMessages.writePrepareRequest(
                "request-1",
                "00000000-0000-0000-0000-000000000123",
                "Steve",
                "survival-1",
                "survival-2",
                5000,
                SHARED_SECRET
        ).length > 0);
    }

    @Test
    public void transferRequestUsesIntentModePayload() throws Exception {
        byte[] payload = PlayerStateTransferMessages.writePrepareRequest(
                "request-1",
                "00000000-0000-0000-0000-000000000123",
                "Steve",
                "survival-1",
                "survival-2",
                5000,
                SHARED_SECRET
        );

        DataInputStream input = new DataInputStream(new ByteArrayInputStream(payload));
        assertEquals(PlayerStateTransferMessages.MAGIC, input.readInt());
        assertEquals(PlayerStateTransferMessages.VERSION, input.readByte());
        assertEquals("prepare-transfer-intent", input.readUTF());
        String requestId = input.readUTF();
        String transferId = input.readUTF();
        String fencingToken = input.readUTF();
        assertEquals("request-1", requestId);
        assertFalse("transfer id should not reuse request id", requestId.equals(transferId));
        assertTrue("fencing token should be generated", fencingToken.length() >= 16);
        assertEquals("00000000-0000-0000-0000-000000000123", input.readUTF());
        assertEquals("Steve", input.readUTF());
        assertEquals("survival-1", input.readUTF());
        assertEquals("survival-2", input.readUTF());
        long requestedAt = input.readLong();
        long deadlineAt = input.readLong();
        assertEquals(5000L, deadlineAt - requestedAt);
        assertEquals(5000, input.readInt());
        assertTrue("signed token should be present", input.readUTF().length() > 0);
    }

    @Test
    public void reconnectAfterReleaseRequiresTargetAccess() {
        PlayerStateTransferBarrier barrier = new PlayerStateTransferBarrier(null, config());
        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000123");
        AtomicInteger connectCount = new AtomicInteger();
        try {
            barrier.reconnectAfterRelease(fakePlayer(playerId, connectCount), fakeServerInfo("admin", false));

            assertEquals(0, connectCount.get());
            assertTrue(barrier.shouldIntercept(playerId, "survival-1", "admin"));
        } finally {
            barrier.shutdown();
        }
    }

    @Test
    public void reconnectAfterReleaseMarksBypassWhenTargetAccessIsAllowed() {
        PlayerStateTransferBarrier barrier = new PlayerStateTransferBarrier(null, config());
        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000123");
        AtomicInteger connectCount = new AtomicInteger();
        try {
            barrier.reconnectAfterRelease(fakePlayer(playerId, connectCount), fakeServerInfo("survival-2", true));

            assertEquals(1, connectCount.get());
            assertFalse(barrier.shouldIntercept(playerId, "survival-1", "survival-2"));
            assertTrue(barrier.shouldIntercept(playerId, "survival-1", "survival-2"));
        } finally {
            barrier.shutdown();
        }
    }

    private ProxyBridgeConfig config() {
        return new ProxyBridgeConfig(
                "127.0.0.1",
                19132,
                SHARED_SECRET,
                3000,
                true,
                true,
                "",
                Collections.<String, String>emptyMap(),
                true,
                5000,
                PlayerStateTransferMessages.DEFAULT_CHANNEL,
                "角色数据正在保存，请稍后再试。"
        );
    }

    private Server fakeServer(final String name) {
        final ServerInfo info = (ServerInfo) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{ServerInfo.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("getName".equals(method.getName())) {
                            return name;
                        }
                        return null;
                    }
                }
        );
        return (Server) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{Server.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("getInfo".equals(method.getName())) {
                            return info;
                        }
                        return null;
                    }
                }
        );
    }

    private ServerInfo fakeServerInfo(final String name, final boolean canAccess) {
        return (ServerInfo) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{ServerInfo.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("getName".equals(method.getName())) {
                            return name;
                        }
                        if ("canAccess".equals(method.getName())) {
                            return canAccess;
                        }
                        if ("isRestricted".equals(method.getName())) {
                            return !canAccess;
                        }
                        return defaultValue(method.getReturnType());
                    }
                }
        );
    }

    private ProxiedPlayer fakePlayer(final UUID playerId, final AtomicInteger connectCount) {
        return (ProxiedPlayer) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{ProxiedPlayer.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String methodName = method.getName();
                        if ("getUniqueId".equals(methodName)) {
                            return playerId;
                        }
                        if ("getName".equals(methodName)) {
                            return "Steve";
                        }
                        if ("isConnected".equals(methodName)) {
                            return true;
                        }
                        if ("connect".equals(methodName)) {
                            connectCount.incrementAndGet();
                            return null;
                        }
                        if ("sendMessage".equals(methodName)) {
                            return null;
                        }
                        return defaultValue(method.getReturnType());
                    }
                }
        );
    }

    private Object defaultValue(Class<?> returnType) {
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        if (returnType == byte.class) {
            return (byte) 0;
        }
        if (returnType == void.class) {
            return null;
        }
        if (returnType == String.class) {
            return "";
        }
        return null;
    }
}

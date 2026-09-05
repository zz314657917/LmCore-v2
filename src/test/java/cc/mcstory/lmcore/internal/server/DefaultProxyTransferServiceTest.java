package cc.mcstory.lmcore.internal.server;

import cc.mcstory.lmcore.api.ProxyTransferResult;
import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.junit.Test;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class DefaultProxyTransferServiceTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    public void disabledBridgeFailsClosedWithoutScheduling() throws Exception {
        AtomicBoolean scheduled = new AtomicBoolean();
        DefaultProxyTransferService service = new DefaultProxyTransferService(
                null,
                scheduler(scheduled),
                serverIdentity("cell-01")
        );
        YamlConfiguration config = new YamlConfiguration();
        config.set("server.proxy-bridge.enabled", false);
        service.reload(config);

        ProxyTransferResult result = service.transfer(
                UUID.fromString("00000000-0000-0000-0000-000000000123"),
                "cell-02"
        ).get();

        assertFalse(result.isSuccess());
        assertFalse(scheduled.get());
    }

    @Test
    public void invalidBridgeSecretFailsClosedWithoutScheduling() throws Exception {
        AtomicBoolean scheduled = new AtomicBoolean();
        DefaultProxyTransferService service = new DefaultProxyTransferService(
                null,
                scheduler(scheduled),
                serverIdentity("cell-01")
        );
        YamlConfiguration config = new YamlConfiguration();
        config.set("server.proxy-bridge.enabled", true);
        config.set("server.proxy-bridge.shared-secret", "short");
        service.reload(config);

        ProxyTransferResult result = service.transfer(
                UUID.fromString("00000000-0000-0000-0000-000000000123"),
                "cell-02"
        ).get();

        assertFalse(result.isSuccess());
        assertFalse(scheduled.get());
    }

    @Test
    public void signedTransferRoundTripAcceptsMatchingProxyResponse() throws Exception {
        final ServerSocket bridge = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicReference<Throwable> bridgeFailure = new AtomicReference<Throwable>();
        Thread bridgeThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try (Socket client = bridge.accept();
                     DataInputStream in = new DataInputStream(client.getInputStream());
                     DataOutputStream out = new DataOutputStream(client.getOutputStream())) {
                    assertEquals(ProxyBridgeProtocol.MAGIC, in.readInt());
                    assertEquals(ProxyBridgeProtocol.VERSION, in.readByte());
                    byte operation = in.readByte();
                    assertEquals(ProxyBridgeProtocol.OP_TRANSFER_PLAYER, operation);
                    String serverId = in.readUTF();
                    long timestamp = in.readLong();
                    String nonce = in.readUTF();
                    String playerUuid = in.readUTF();
                    String targetServerId = in.readUTF();
                    String signature = in.readUTF();
                    assertEquals("cell-01", serverId);
                    assertEquals("00000000-0000-0000-0000-000000000123", playerUuid);
                    assertEquals("cell-02", targetServerId);
                    assertEquals(ProxyBridgeProtocol.signTransferPlayer(
                            SECRET, serverId, timestamp, nonce, playerUuid, targetServerId), signature);

                    String message = "player connected to target server";
                    out.writeInt(ProxyBridgeProtocol.MAGIC);
                    out.writeByte(ProxyBridgeProtocol.VERSION);
                    out.writeByte(operation);
                    out.writeUTF(nonce);
                    out.writeBoolean(true);
                    out.writeUTF("OK");
                    out.writeUTF(message);
                    out.writeInt(0);
                    out.writeUTF(ProxyBridgeProtocol.signResponse(
                            SECRET,
                            operation,
                            serverId,
                            timestamp,
                            nonce,
                            true,
                            "OK",
                            message,
                            Collections.<String>emptyList()
                    ));
                    out.flush();
                } catch (Throwable throwable) {
                    bridgeFailure.set(throwable);
                } finally {
                    finished.countDown();
                }
            }
        }, "LmCore-ProxyTransferServiceTest");
        bridgeThread.setDaemon(true);
        bridgeThread.start();

        try {
            DefaultProxyTransferService service = new DefaultProxyTransferService(
                    null,
                    scheduler(new AtomicBoolean()),
                    serverIdentity("cell-01")
            );
            YamlConfiguration config = new YamlConfiguration();
            config.set("server.proxy-bridge.enabled", true);
            config.set("server.proxy-bridge.host", "127.0.0.1");
            config.set("server.proxy-bridge.port", bridge.getLocalPort());
            config.set("server.proxy-bridge.shared-secret", SECRET);
            config.set("server.proxy-bridge.connect-timeout-ms", 1000);
            config.set("server.proxy-bridge.transfer-read-timeout-ms", 1000);
            service.reload(config);

            ProxyTransferResult result = service.transfer(
                    UUID.fromString("00000000-0000-0000-0000-000000000123"),
                    "cell-02"
            ).get(2L, TimeUnit.SECONDS);

            assertTrue(result.isSuccess());
            assertEquals("OK", result.getCode());
            assertTrue(finished.await(2L, TimeUnit.SECONDS));
            assertNull(bridgeFailure.get());
        } finally {
            bridge.close();
        }
    }

    private SchedulerService scheduler(final AtomicBoolean scheduled) {
        return new SchedulerService() {
            @Override
            public BukkitTask runSync(Plugin owner, Runnable task) {
                return null;
            }

            @Override
            public BukkitTask runAsync(Plugin owner, Runnable task) {
                scheduled.set(true);
                task.run();
                return null;
            }

            @Override
            public BukkitTask runLater(Plugin owner, Runnable task, long delayTicks) {
                return null;
            }

            @Override
            public BukkitTask runTimer(Plugin owner, Runnable task, long delayTicks, long periodTicks) {
                return null;
            }

            @Override
            public void cancelTasks(Plugin owner) {
            }
        };
    }

    private ServerIdentityService serverIdentity(final String serverId) {
        return new ServerIdentityService() {
            @Override
            public String serverId() {
                return serverId;
            }

            @Override
            public String serverGroup() {
                return "test";
            }

            @Override
            public String serverDisplayName() {
                return serverId;
            }

            @Override
            public String statusMessage() {
                return "test";
            }
        };
    }
}

package cc.mcstory.lmcore.internal.server;

import cc.mcstory.lmcore.api.ProxyTransferResult;
import cc.mcstory.lmcore.api.ProxyTransferService;
import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class DefaultProxyTransferService implements ProxyTransferService {
    private static final int DEFAULT_TRANSFER_READ_TIMEOUT_MS = 15000;

    private final JavaPlugin plugin;
    private final SchedulerService scheduler;
    private final ServerIdentityService serverIdentity;

    private volatile boolean bridgeEnabled;
    private volatile String bridgeHost = "127.0.0.1";
    private volatile int bridgePort = 19132;
    private volatile String bridgeSecret = "";
    private volatile int connectTimeoutMs = 3000;
    private volatile int readTimeoutMs = DEFAULT_TRANSFER_READ_TIMEOUT_MS;
    private volatile String lastStatus = "not initialized";
    private volatile boolean stopped;

    public DefaultProxyTransferService(JavaPlugin plugin,
                                       SchedulerService scheduler,
                                       ServerIdentityService serverIdentity) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.serverIdentity = serverIdentity;
    }

    public synchronized void reload(FileConfiguration config) {
        stopped = false;
        bridgeEnabled = config.getBoolean("server.proxy-bridge.enabled", false);
        bridgeHost = defaultIfBlank(config.getString("server.proxy-bridge.host"), "127.0.0.1");
        bridgePort = normalizePort(config.getInt("server.proxy-bridge.port", 19132), 19132);
        bridgeSecret = ProxyBridgeSecretResolver.resolve(config);
        connectTimeoutMs = positiveInt(config.getInt("server.proxy-bridge.connect-timeout-ms", 3000), 3000);
        readTimeoutMs = positiveInt(
                config.getInt("server.proxy-bridge.transfer-read-timeout-ms", DEFAULT_TRANSFER_READ_TIMEOUT_MS),
                DEFAULT_TRANSFER_READ_TIMEOUT_MS
        );
        String secretError = ProxyBridgeSecretResolver.validationError(bridgeSecret);
        if (!bridgeEnabled) {
            lastStatus = "disabled";
        } else if (!secretError.isEmpty()) {
            lastStatus = "disabled, " + secretError;
        } else {
            lastStatus = "enabled, endpoint=" + bridgeHost + ":" + bridgePort;
        }
    }

    public synchronized void shutdown() {
        stopped = true;
        lastStatus = "stopped";
    }

    @Override
    public CompletableFuture<ProxyTransferResult> transfer(final UUID playerId, final String targetServerId) {
        final CompletableFuture<ProxyTransferResult> future = new CompletableFuture<ProxyTransferResult>();
        String validationError = validationError(playerId, targetServerId);
        if (!validationError.isEmpty()) {
            future.complete(ProxyTransferResult.failure("NOT_AVAILABLE", validationError));
            return future;
        }
        try {
            scheduler.runAsync(plugin, new Runnable() {
                @Override
                public void run() {
                    ProxyTransferResult result;
                    try {
                        result = transferNow(playerId, targetServerId.trim());
                    } catch (Exception exception) {
                        result = ProxyTransferResult.failure("BRIDGE_ERROR", safeMessage(exception));
                    }
                    lastStatus = "last-result=" + result.getCode() + ", target=" + targetServerId.trim();
                    future.complete(result);
                }
            });
        } catch (RuntimeException exception) {
            future.complete(ProxyTransferResult.failure("SCHEDULE_FAILED", safeMessage(exception)));
        }
        return future;
    }

    @Override
    public String statusMessage() {
        return lastStatus;
    }

    private ProxyTransferResult transferNow(UUID playerId, String targetServerId) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(bridgeHost, bridgePort), connectTimeoutMs);
            socket.setSoTimeout(readTimeoutMs);

            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            ProxyBridgeProtocol.RequestContext request = ProxyBridgeProtocol.writeTransferPlayerRequestWithContext(
                    out,
                    serverIdentity.serverId(),
                    bridgeSecret,
                    playerId.toString(),
                    targetServerId
            );
            out.flush();

            DataInputStream in = new DataInputStream(socket.getInputStream());
            if (in.readInt() != ProxyBridgeProtocol.MAGIC) {
                throw new IOException("unexpected protocol magic");
            }
            byte version = in.readByte();
            if (version != ProxyBridgeProtocol.VERSION) {
                throw new IOException("unsupported protocol version " + version);
            }
            byte operation = in.readByte();
            String nonce = in.readUTF();
            if (operation != request.operation() || !request.nonce().equals(nonce)) {
                throw new IOException("bridge response does not match request");
            }
            boolean success = in.readBoolean();
            String code = in.readUTF();
            String message = in.readUTF();
            int valueCount = in.readInt();
            if (valueCount != 0) {
                throw new IOException("unexpected transfer response value count " + valueCount);
            }
            String signature = in.readUTF();
            if (!ProxyBridgeProtocol.verifyResponse(
                    bridgeSecret,
                    request,
                    success,
                    code,
                    message,
                    Collections.<String>emptyList(),
                    signature)) {
                throw new IOException("invalid bridge response signature");
            }
            return success
                    ? ProxyTransferResult.success(code, message)
                    : ProxyTransferResult.failure(code, message);
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private String validationError(UUID playerId, String targetServerId) {
        if (stopped) {
            return "proxy transfer service is stopped";
        }
        if (!bridgeEnabled) {
            return "proxy bridge is disabled";
        }
        String secretError = ProxyBridgeSecretResolver.validationError(bridgeSecret);
        if (!secretError.isEmpty()) {
            return secretError;
        }
        if (playerId == null) {
            return "player id is required";
        }
        if (targetServerId == null || targetServerId.trim().isEmpty()) {
            return "target server id is required";
        }
        if (serverIdentity == null || serverIdentity.serverId() == null || serverIdentity.serverId().trim().isEmpty()) {
            return "local server identity is unavailable";
        }
        return "";
    }

    private int normalizePort(int value, int fallback) {
        return value > 0 && value <= 65535 ? value : fallback;
    }

    private int positiveInt(int value, int fallback) {
        return value > 0 ? value : fallback;
    }

    private String defaultIfBlank(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        return message == null || message.trim().isEmpty()
                ? (throwable == null ? "unknown" : throwable.getClass().getSimpleName())
                : message;
    }
}

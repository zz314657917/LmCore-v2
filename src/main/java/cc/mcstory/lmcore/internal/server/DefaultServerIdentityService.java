package cc.mcstory.lmcore.internal.server;

import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Set;

public final class DefaultServerIdentityService implements ServerIdentityService {
    private final JavaPlugin plugin;
    private final SchedulerService scheduler;

    private volatile String configuredServerId = "default";
    private volatile String configuredServerGroup = "default";
    private volatile String configuredDisplayName = "默认服务器";
    private volatile String currentServerId = "default";
    private volatile String currentServerGroup = "default";
    private volatile String currentDisplayName = "默认服务器";
    private volatile String source = "config";

    private volatile boolean bridgeEnabled;
    private volatile String bridgeHost = "127.0.0.1";
    private volatile int bridgePort = 19132;
    private volatile String bridgeSecret = "";
    private volatile int connectTimeoutMs = 3000;
    private volatile int readTimeoutMs = 3000;
    private volatile long refreshIntervalTicks = 1200L;
    private volatile boolean syncDisplayNameWithProxyId;
    private volatile String lastError = "disabled";

    private volatile int localServerPort;
    private volatile String localServerIp = "";
    private volatile boolean queryInFlight;
    private volatile long generation;
    private volatile BukkitTask refreshTask;

    public DefaultServerIdentityService(JavaPlugin plugin, SchedulerService scheduler) {
        this.plugin = plugin;
        this.scheduler = scheduler;
    }

    public synchronized void reload(FileConfiguration config) {
        generation++;
        configuredServerId = normalizeServerId(config.getString("server.id"));
        configuredServerGroup = normalizeServerGroup(config.getString("server.group"), configuredServerId);
        configuredDisplayName = normalizeDisplayName(config.getString("server.display-name"), configuredServerId);
        currentServerId = configuredServerId;
        currentServerGroup = configuredServerGroup;
        currentDisplayName = configuredDisplayName;
        source = "config";

        bridgeEnabled = config.getBoolean("server.proxy-bridge.enabled", false);
        bridgeHost = defaultIfBlank(config.getString("server.proxy-bridge.host"), "127.0.0.1");
        bridgePort = normalizePort(config.getInt("server.proxy-bridge.port", 19132), 19132);
        bridgeSecret = ProxyBridgeSecretResolver.resolve(config);
        connectTimeoutMs = positiveInt(config.getInt("server.proxy-bridge.connect-timeout-ms", 3000), 3000);
        readTimeoutMs = positiveInt(config.getInt("server.proxy-bridge.read-timeout-ms", 3000), 3000);
        refreshIntervalTicks = positiveTicks(config.getLong("server.proxy-bridge.refresh-interval-seconds", 60L) * 20L, 1200L);
        syncDisplayNameWithProxyId = config.getBoolean("server.proxy-bridge.sync-display-name-with-proxy-id", false);

        localServerPort = Bukkit.getPort();
        localServerIp = trimToEmpty(Bukkit.getIp());
        queryInFlight = false;
        lastError = bridgeEnabled ? "pending" : "disabled";

        cancelRefreshTask();
        if (!bridgeEnabled) {
            return;
        }

        final long currentGeneration = generation;
        requestResolveAsync(currentGeneration);
        refreshTask = scheduler.runTimer(plugin, new Runnable() {
            @Override
            public void run() {
                requestResolveAsync(currentGeneration);
            }
        }, refreshIntervalTicks, refreshIntervalTicks);
    }

    public synchronized void shutdown() {
        generation++;
        queryInFlight = false;
        cancelRefreshTask();
    }

    @Override
    public String serverId() {
        return currentServerId;
    }

    @Override
    public String serverGroup() {
        return currentServerGroup;
    }

    @Override
    public String serverDisplayName() {
        return currentDisplayName;
    }

    @Override
    public String statusMessage() {
        return "source=" + source
                + ", bridge-enabled=" + bridgeEnabled
                + ", endpoint=" + bridgeHost + ":" + bridgePort
                + ", server-id=" + currentServerId
                + ", server-group=" + currentServerGroup
                + ", last-error=" + lastError;
    }

    public String source() {
        return source;
    }

    private void requestResolveAsync(final long currentGeneration) {
        if (!bridgeEnabled) {
            return;
        }
        synchronized (this) {
            if (generation != currentGeneration || queryInFlight) {
                return;
            }
            queryInFlight = true;
        }
        scheduler.runAsync(plugin, new Runnable() {
            @Override
            public void run() {
                BridgeResponse response;
                try {
                    response = resolveFromBridge();
                } catch (Exception e) {
                    response = BridgeResponse.failure("IO_ERROR", safeMessage(e));
                }
                applyResponse(currentGeneration, response);
            }
        });
    }

    private void applyResponse(long currentGeneration, BridgeResponse response) {
        String previousSource;
        String previousServerId;
        String previousError;
        synchronized (this) {
            if (generation != currentGeneration) {
                queryInFlight = false;
                return;
            }
            queryInFlight = false;
            previousSource = source;
            previousServerId = currentServerId;
            previousError = lastError;
            if (response.isSuccess()) {
                currentServerId = normalizeServerId(response.getServerId());
                currentServerGroup = normalizeServerGroup(response.getServerGroup(), currentServerId);
                currentDisplayName = syncDisplayNameWithProxyId || isBlank(configuredDisplayName)
                        ? currentServerId
                        : configuredDisplayName;
                source = "waterfall-bridge";
                lastError = "none";
            } else {
                lastError = response.getCode() + (isBlank(response.getMessage()) ? "" : ":" + response.getMessage());
            }
        }

        if (response.isSuccess()) {
            if (!"waterfall-bridge".equals(previousSource) || !currentServerId.equals(previousServerId)) {
                plugin.getLogger().info("LmCore resolved server id from waterfall bridge: " + currentServerId);
            }
            return;
        }
        if (!lastError.equals(previousError)) {
            plugin.getLogger().warning("LmCore waterfall bridge resolve failed: " + lastError);
        }
    }

    private BridgeResponse resolveFromBridge() {
        String secretError = ProxyBridgeSecretResolver.validationError(bridgeSecret);
        if (!secretError.isEmpty()) {
            return BridgeResponse.failure("INVALID_CONFIG", secretError);
        }

        Set<String> candidates = collectAddressCandidates();
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(bridgeHost, bridgePort), connectTimeoutMs);
            socket.setSoTimeout(readTimeoutMs);

            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            ProxyBridgeProtocol.RequestContext request = ProxyBridgeProtocol.writeResolveRequestWithContext(
                    out,
                    configuredServerId,
                    bridgeSecret,
                    localServerPort,
                    localServerIp,
                    candidates
            );
            out.flush();

            DataInputStream in = new DataInputStream(socket.getInputStream());
            int magic = in.readInt();
            if (magic != ProxyBridgeProtocol.MAGIC) {
                return BridgeResponse.failure("BAD_RESPONSE", "unexpected protocol magic");
            }
            byte version = in.readByte();
            if (version != ProxyBridgeProtocol.VERSION) {
                return BridgeResponse.failure("BAD_RESPONSE", "unsupported protocol version " + version);
            }
            byte operation = in.readByte();
            String nonce = in.readUTF();
            if (operation != request.operation() || !request.nonce().equals(nonce)) {
                return BridgeResponse.failure("BAD_RESPONSE", "bridge response does not match request");
            }
            boolean success = in.readBoolean();
            String code = in.readUTF();
            String message = in.readUTF();
            String serverId = in.readUTF();
            String serverGroup = in.readUTF();
            String signature = in.readUTF();
            if (!ProxyBridgeProtocol.verifyResponse(
                    bridgeSecret,
                    request,
                    success,
                    code,
                    message,
                    Arrays.asList(serverId, serverGroup),
                    signature)) {
                return BridgeResponse.failure("BAD_RESPONSE", "invalid bridge response signature");
            }
            if (!success) {
                return BridgeResponse.failure(code, message);
            }
            if (isBlank(serverId)) {
                return BridgeResponse.failure("BAD_RESPONSE", "empty server id");
            }
            return BridgeResponse.success(serverId, serverGroup, code, message);
        } catch (IOException e) {
            return BridgeResponse.failure("IO_ERROR", safeMessage(e));
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private Set<String> collectAddressCandidates() {
        Set<String> values = new LinkedHashSet<String>();
        addCandidate(values, localServerIp);
        addCandidate(values, "127.0.0.1");
        addCandidate(values, "localhost");
        addCandidate(values, "::1");

        try {
            InetAddress localHost = InetAddress.getLocalHost();
            addAddress(values, localHost);
        } catch (Exception ignored) {
        }

        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    addAddress(values, addresses.nextElement());
                }
            }
        } catch (Exception ignored) {
        }
        return values;
    }

    private void addAddress(Set<String> values, InetAddress address) {
        if (address == null) {
            return;
        }
        addCandidate(values, address.getHostAddress());
        addCandidate(values, address.getHostName());
        addCandidate(values, address.getCanonicalHostName());
    }

    private void addCandidate(Set<String> values, String candidate) {
        String normalized = trimToEmpty(candidate);
        if (normalized.isEmpty()) {
            return;
        }
        values.add(normalized.toLowerCase());
    }

    private synchronized void cancelRefreshTask() {
        BukkitTask currentTask = refreshTask;
        refreshTask = null;
        if (currentTask != null) {
            currentTask.cancel();
        }
    }

    private int positiveInt(int value, int fallback) {
        return value > 0 ? value : fallback;
    }

    private long positiveTicks(long value, long fallback) {
        return value > 0L ? value : fallback;
    }

    private int normalizePort(int value, int fallback) {
        return value > 0 && value <= 65535 ? value : fallback;
    }

    private String normalizeServerId(String value) {
        String normalized = trimToNull(value);
        if (normalized != null) {
            return normalized;
        }
        String bukkitServerName = trimToNull(Bukkit.getServerName());
        return bukkitServerName == null ? "default" : bukkitServerName;
    }

    private String normalizeDisplayName(String value, String fallback) {
        String normalized = trimToNull(value);
        return normalized == null ? fallback : normalized;
    }

    private String normalizeServerGroup(String value, String fallback) {
        String normalized = trimToNull(value);
        return normalized == null ? normalizeServerId(fallback) : normalized;
    }

    private String defaultIfBlank(String value, String fallback) {
        String normalized = trimToNull(value);
        return normalized == null ? fallback : normalized;
    }

    private String trimToNull(String value) {
        String trimmed = trimToEmpty(value);
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private boolean isBlank(String value) {
        return trimToNull(value) == null;
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return throwable == null ? "unknown" : throwable.getClass().getSimpleName();
        }
        return message.trim();
    }

    private static final class BridgeResponse {
        private final boolean success;
        private final String serverId;
        private final String serverGroup;
        private final String code;
        private final String message;

        private BridgeResponse(boolean success, String serverId, String serverGroup, String code, String message) {
            this.success = success;
            this.serverId = serverId;
            this.serverGroup = serverGroup;
            this.code = code == null ? "UNKNOWN" : code;
            this.message = message == null ? "" : message;
        }

        public static BridgeResponse success(String serverId, String serverGroup, String code, String message) {
            return new BridgeResponse(true, serverId, serverGroup, code, message);
        }

        public static BridgeResponse failure(String code, String message) {
            return new BridgeResponse(false, "", "", code, message);
        }

        public boolean isSuccess() {
            return success;
        }

        public String getServerId() {
            return serverId;
        }

        public String getServerGroup() {
            return serverGroup;
        }

        public String getCode() {
            return code;
        }

        public String getMessage() {
            return message;
        }
    }
}

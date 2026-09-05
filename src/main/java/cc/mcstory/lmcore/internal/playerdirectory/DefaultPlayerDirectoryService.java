package cc.mcstory.lmcore.internal.playerdirectory;

import cc.mcstory.lmcore.api.PlayerDirectoryEntry;
import cc.mcstory.lmcore.api.PlayerDirectoryService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import cc.mcstory.lmcore.internal.server.ProxyBridgeProtocol;
import cc.mcstory.lmcore.internal.server.ProxyBridgeSecretResolver;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

public final class DefaultPlayerDirectoryService implements PlayerDirectoryService {
    private static final int MAX_PLAYER_COUNT = 10000;
    private static final long DEFAULT_CACHE_TTL_MILLIS = 1000L;

    private final JavaPlugin plugin;
    private final ServerIdentityService serverIdentity;
    private final BooleanSupplier primaryThreadChecker;
    private final DirectorySource localSource;
    private final DirectorySource bridgeSource;
    private final AsyncRunner asyncRunner;
    private final AtomicBoolean bridgeRefreshRunning = new AtomicBoolean();

    private volatile boolean bridgeEnabled;
    private volatile String bridgeHost = "127.0.0.1";
    private volatile int bridgePort = 19132;
    private volatile String bridgeSecret = "";
    private volatile int connectTimeoutMs = 3000;
    private volatile int readTimeoutMs = 3000;
    private volatile long cacheTtlMillis = DEFAULT_CACHE_TTL_MILLIS;
    private volatile String lastStatus = "not initialized";
    private volatile boolean stopped;
    private volatile BridgeCache bridgeCache = BridgeCache.empty();

    public DefaultPlayerDirectoryService(JavaPlugin plugin, ServerIdentityService serverIdentity) {
        this(plugin, serverIdentity, new BooleanSupplier() {
            @Override
            public boolean getAsBoolean() {
                try {
                    return Bukkit.isPrimaryThread();
                } catch (RuntimeException exception) {
                    return false;
                }
            }
        }, null, null, null);
    }

    DefaultPlayerDirectoryService(JavaPlugin plugin,
                                  ServerIdentityService serverIdentity,
                                  BooleanSupplier primaryThreadChecker,
                                  DirectorySource localSource,
                                  DirectorySource bridgeSource,
                                  AsyncRunner asyncRunner) {
        this.plugin = plugin;
        this.serverIdentity = serverIdentity;
        this.primaryThreadChecker = primaryThreadChecker == null ? new BooleanSupplier() {
            @Override
            public boolean getAsBoolean() {
                return false;
            }
        } : primaryThreadChecker;
        this.localSource = localSource == null ? new DirectorySource() {
            @Override
            public List<PlayerDirectoryEntry> list() {
                return listLocalPlayers();
            }
        } : localSource;
        this.bridgeSource = bridgeSource == null ? new DirectorySource() {
            @Override
            public List<PlayerDirectoryEntry> list() throws IOException {
                return listFromBridge();
            }
        } : bridgeSource;
        this.asyncRunner = asyncRunner == null ? new AsyncRunner() {
            @Override
            public void run(Runnable task) {
                if (DefaultPlayerDirectoryService.this.plugin == null) {
                    Thread thread = new Thread(task, "LmCore-PlayerDirectoryRefresh");
                    thread.setDaemon(true);
                    thread.start();
                    return;
                }
                Bukkit.getScheduler().runTaskAsynchronously(DefaultPlayerDirectoryService.this.plugin, task);
            }
        } : asyncRunner;
    }

    public synchronized void reload(FileConfiguration config) {
        stopped = false;
        bridgeEnabled = config.getBoolean("server.proxy-bridge.enabled", false);
        bridgeHost = defaultIfBlank(config.getString("server.proxy-bridge.host"), "127.0.0.1");
        bridgePort = normalizePort(config.getInt("server.proxy-bridge.port", 19132), 19132);
        bridgeSecret = ProxyBridgeSecretResolver.resolve(config);
        connectTimeoutMs = positiveInt(config.getInt("server.proxy-bridge.connect-timeout-ms", 3000), 3000);
        readTimeoutMs = positiveInt(config.getInt("server.proxy-bridge.read-timeout-ms", 3000), 3000);
        cacheTtlMillis = positiveLong(config.getLong("server.proxy-bridge.player-directory-cache-ttl-ms", DEFAULT_CACHE_TTL_MILLIS), DEFAULT_CACHE_TTL_MILLIS);
        bridgeCache = BridgeCache.empty();
        bridgeRefreshRunning.set(false);
        lastStatus = bridgeEnabled
                ? "bridge enabled, endpoint=" + bridgeHost + ":" + bridgePort
                : "local-only";
    }

    public synchronized void shutdown() {
        stopped = true;
        bridgeRefreshRunning.set(false);
        bridgeCache = BridgeCache.empty();
        lastStatus = "stopped";
    }

    @Override
    public List<PlayerDirectoryEntry> listOnlinePlayers() {
        if (!bridgeEnabled) {
            List<PlayerDirectoryEntry> entries = listLocal();
            lastStatus = "local-only, count=" + entries.size();
            return entries;
        }
        String secretError = ProxyBridgeSecretResolver.validationError(bridgeSecret);
        if (!secretError.isEmpty()) {
            List<PlayerDirectoryEntry> entries = listLocal();
            lastStatus = "bridge fallback to local, " + secretError + ", count=" + entries.size();
            return entries;
        }
        if (primaryThreadChecker.getAsBoolean()) {
            return listCachedOrLocalAndRefresh();
        }
        return listFromBridgeOrLocal();
    }

    private List<PlayerDirectoryEntry> listCachedOrLocalAndRefresh() {
        BridgeCache cache = bridgeCache;
        long now = System.currentTimeMillis();
        if (cache.validAt(now)) {
            List<PlayerDirectoryEntry> entries = cache.copy();
            lastStatus = "bridge cache, endpoint=" + bridgeHost + ":" + bridgePort + ", count=" + entries.size();
            return entries;
        }
        boolean scheduled = scheduleBridgeRefresh();
        List<PlayerDirectoryEntry> entries = listLocal();
        lastStatus = "bridge main-thread fallback to local, refresh=" + (scheduled ? "scheduled" : "not-scheduled") + ", count=" + entries.size();
        return entries;
    }

    private List<PlayerDirectoryEntry> listFromBridgeOrLocal() {
        try {
            List<PlayerDirectoryEntry> entries = normalizeEntries(bridgeSource.list());
            updateBridgeCache(entries);
            lastStatus = "bridge available, endpoint=" + bridgeHost + ":" + bridgePort + ", count=" + entries.size();
            return copy(entries);
        } catch (Exception e) {
            List<PlayerDirectoryEntry> entries = listLocal();
            lastStatus = "bridge fallback to local, reason=" + safeMessage(e) + ", count=" + entries.size();
            warnBridgeFailure(e);
            return entries;
        }
    }

    @Override
    public Optional<PlayerDirectoryEntry> findOnlinePlayer(UUID playerId) {
        if (playerId == null) {
            return Optional.empty();
        }
        for (PlayerDirectoryEntry entry : listOnlinePlayers()) {
            if (playerId.equals(entry.getPlayerId())) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    @Override
    public String statusMessage() {
        return lastStatus;
    }

    private List<PlayerDirectoryEntry> listLocalPlayers() {
        List<PlayerDirectoryEntry> entries = new ArrayList<PlayerDirectoryEntry>();
        String currentServerId = defaultIfBlank(serverIdentity.serverId(), "default");
        for (Player player : Bukkit.getOnlinePlayers()) {
            entries.add(new PlayerDirectoryEntry(player.getUniqueId(), player.getName(), currentServerId));
        }
        sort(entries);
        return entries;
    }

    private List<PlayerDirectoryEntry> listFromBridge() throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(bridgeHost, bridgePort), connectTimeoutMs);
            socket.setSoTimeout(readTimeoutMs);

            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            ProxyBridgeProtocol.RequestContext request = ProxyBridgeProtocol.writeListPlayersRequestWithContext(
                    out,
                    defaultIfBlank(serverIdentity.serverId(), "default"),
                    bridgeSecret
            );
            out.flush();

            DataInputStream in = new DataInputStream(socket.getInputStream());
            int magic = in.readInt();
            if (magic != ProxyBridgeProtocol.MAGIC) {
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
            int count = in.readInt();
            if (count < 0 || count > MAX_PLAYER_COUNT) {
                throw new IOException("invalid player count " + count);
            }

            List<String> responseValues = new ArrayList<String>(count * 3);
            for (int index = 0; index < count; index++) {
                responseValues.add(in.readUTF());
                responseValues.add(in.readUTF());
                responseValues.add(in.readUTF());
            }
            String signature = in.readUTF();
            if (!ProxyBridgeProtocol.verifyResponse(
                    bridgeSecret,
                    request,
                    success,
                    code,
                    message,
                    responseValues,
                    signature)) {
                throw new IOException("invalid bridge response signature");
            }
            if (!success) {
                throw new IOException(code + (message.isEmpty() ? "" : ":" + message));
            }

            List<PlayerDirectoryEntry> entries = new ArrayList<PlayerDirectoryEntry>(count);
            for (int index = 0; index < responseValues.size(); index += 3) {
                entries.add(new PlayerDirectoryEntry(
                        UUID.fromString(responseValues.get(index)),
                        responseValues.get(index + 1),
                        responseValues.get(index + 2)
                ));
            }
            sort(entries);
            return entries;
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private List<PlayerDirectoryEntry> listLocal() {
        List<PlayerDirectoryEntry> entries;
        try {
            entries = normalizeEntries(localSource.list());
        } catch (IOException exception) {
            throw new IllegalStateException("local player directory unavailable", exception);
        }
        return entries;
    }

    private boolean scheduleBridgeRefresh() {
        if (stopped || !bridgeRefreshRunning.compareAndSet(false, true)) {
            return false;
        }
        try {
            asyncRunner.run(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (!stopped && bridgeEnabled
                                && ProxyBridgeSecretResolver.validationError(bridgeSecret).isEmpty()) {
                            List<PlayerDirectoryEntry> entries = normalizeEntries(bridgeSource.list());
                            updateBridgeCache(entries);
                            lastStatus = "bridge refresh ok, endpoint=" + bridgeHost + ":" + bridgePort + ", count=" + entries.size();
                        }
                    } catch (Exception exception) {
                        lastStatus = "bridge refresh failed, reason=" + safeMessage(exception);
                        warnBridgeFailure(exception);
                    } finally {
                        bridgeRefreshRunning.set(false);
                    }
                }
            });
            return true;
        } catch (RuntimeException exception) {
            bridgeRefreshRunning.set(false);
            lastStatus = "bridge refresh schedule failed, reason=" + safeMessage(exception);
            warnBridgeFailure(exception);
            return false;
        }
    }

    private void updateBridgeCache(List<PlayerDirectoryEntry> entries) {
        List<PlayerDirectoryEntry> copy = normalizeEntries(entries);
        bridgeCache = new BridgeCache(copy, System.currentTimeMillis() + cacheTtlMillis);
    }

    private List<PlayerDirectoryEntry> normalizeEntries(List<PlayerDirectoryEntry> entries) {
        List<PlayerDirectoryEntry> copy = copy(entries);
        sort(copy);
        return copy;
    }

    private List<PlayerDirectoryEntry> copy(List<PlayerDirectoryEntry> entries) {
        return entries == null ? new ArrayList<PlayerDirectoryEntry>() : new ArrayList<PlayerDirectoryEntry>(entries);
    }

    private void warnBridgeFailure(Throwable throwable) {
        if (plugin != null) {
            plugin.getLogger().warning("LmCore player directory bridge failed: " + safeMessage(throwable));
        }
    }

    private void sort(List<PlayerDirectoryEntry> entries) {
        Collections.sort(entries, new Comparator<PlayerDirectoryEntry>() {
            @Override
            public int compare(PlayerDirectoryEntry left, PlayerDirectoryEntry right) {
                int serverCompare = normalize(left.getServerId()).compareTo(normalize(right.getServerId()));
                if (serverCompare != 0) {
                    return serverCompare;
                }
                int nameCompare = normalize(left.getPlayerName()).compareTo(normalize(right.getPlayerName()));
                if (nameCompare != 0) {
                    return nameCompare;
                }
                return String.valueOf(left.getPlayerId()).compareTo(String.valueOf(right.getPlayerId()));
            }
        });
    }

    private String normalize(String value) {
        return trimToEmpty(value).toLowerCase();
    }

    private int positiveInt(int value, int fallback) {
        return value > 0 ? value : fallback;
    }

    private long positiveLong(long value, long fallback) {
        return value > 0L ? value : fallback;
    }

    private int normalizePort(int value, int fallback) {
        return value > 0 && value <= 65535 ? value : fallback;
    }

    private String defaultIfBlank(String value, String fallback) {
        String normalized = trimToEmpty(value);
        return normalized.isEmpty() ? fallback : normalized;
    }

    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return throwable == null ? "unknown" : throwable.getClass().getSimpleName();
        }
        return message.trim();
    }

    interface DirectorySource {
        List<PlayerDirectoryEntry> list() throws IOException;
    }

    interface AsyncRunner {
        void run(Runnable task);
    }

    private static final class BridgeCache {
        private final List<PlayerDirectoryEntry> entries;
        private final long expiresAtMillis;

        private BridgeCache(List<PlayerDirectoryEntry> entries, long expiresAtMillis) {
            this.entries = entries == null ? new ArrayList<PlayerDirectoryEntry>() : new ArrayList<PlayerDirectoryEntry>(entries);
            this.expiresAtMillis = expiresAtMillis;
        }

        private static BridgeCache empty() {
            return new BridgeCache(new ArrayList<PlayerDirectoryEntry>(), 0L);
        }

        private boolean validAt(long now) {
            return expiresAtMillis > now;
        }

        private List<PlayerDirectoryEntry> copy() {
            return new ArrayList<PlayerDirectoryEntry>(entries);
        }
    }
}

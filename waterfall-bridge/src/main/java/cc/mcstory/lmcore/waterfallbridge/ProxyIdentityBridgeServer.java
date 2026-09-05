package cc.mcstory.lmcore.waterfallbridge;

import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.ProxiedPlayer;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

public final class ProxyIdentityBridgeServer {
    private final LmCoreWaterfallBridgePlugin plugin;
    private final ProxyBridgeConfig config;
    private final ProxyTransferCoordinator transferCoordinator;
    private final ReplayNonceCache nonceCache = new ReplayNonceCache();

    private volatile boolean running;
    private volatile ServerSocket serverSocket;
    private volatile Thread acceptThread;
    private volatile ExecutorService workers;
    private final AtomicLong rejectedRequests = new AtomicLong();

    public ProxyIdentityBridgeServer(LmCoreWaterfallBridgePlugin plugin, ProxyBridgeConfig config) {
        this(plugin, config, null);
    }

    public ProxyIdentityBridgeServer(LmCoreWaterfallBridgePlugin plugin,
                                     ProxyBridgeConfig config,
                                     ProxyTransferCoordinator transferCoordinator) {
        this.plugin = plugin;
        this.config = config;
        this.transferCoordinator = transferCoordinator;
    }

    public synchronized void start() throws IOException {
        if (running) {
            return;
        }
        ExecutorService workerPool = newWorkerPool();
        ServerSocket socket = new ServerSocket();
        try {
            socket.bind(new InetSocketAddress(config.getListenerHost(), config.getListenerPort()));
        } catch (IOException exception) {
            workerPool.shutdownNow();
            throw exception;
        }
        workers = workerPool;
        serverSocket = socket;
        running = true;

        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "LmCore-WaterfallBridge");
        thread.setDaemon(true);
        thread.start();
        acceptThread = thread;
    }

    public synchronized void stop() {
        running = false;
        ServerSocket socket = serverSocket;
        serverSocket = null;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
        Thread thread = acceptThread;
        acceptThread = null;
        if (thread != null) {
            thread.interrupt();
        }
        ExecutorService workerPool = workers;
        workers = null;
        if (workerPool != null) {
            workerPool.shutdownNow();
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                final Socket client = serverSocket.accept();
                ExecutorService workerPool = workers;
                if (workerPool == null) {
                    closeQuietly(client);
                    continue;
                }
                try {
                    workerPool.execute(new Runnable() {
                        @Override
                        public void run() {
                            handle(client);
                        }
                    });
                } catch (RejectedExecutionException exception) {
                    rejectOverloaded(client);
                }
            } catch (SocketException e) {
                if (running) {
                    plugin.getLogger().log(Level.WARNING, "LmCoreWaterfallBridge 监听异常。", e);
                }
                return;
            } catch (IOException e) {
                if (running) {
                    plugin.getLogger().log(Level.WARNING, "LmCoreWaterfallBridge 接收请求失败。", e);
                }
            }
        }
    }

    private void handle(Socket client) {
        try {
            client.setSoTimeout(Math.min(config.getSocketTimeoutMs(), config.getRequestDeadlineMs()));
            RequestInputStream limited = new RequestInputStream(
                    client.getInputStream(),
                    config.getMaxRequestBytes(),
                    System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.getRequestDeadlineMs())
            );
            DataInputStream in = new DataInputStream(limited);
            DataOutputStream out = new DataOutputStream(client.getOutputStream());

            limited.checkDeadline();
            int magic = in.readInt();
            if (magic != ProxyBridgeProtocol.MAGIC) {
                return;
            }
            byte version = in.readByte();
            if (version != ProxyBridgeProtocol.VERSION) {
                return;
            }
            byte operation = in.readByte();
            if (operation == ProxyBridgeProtocol.OP_RESOLVE_SERVER) {
                BridgeRequest request = readRequest(in, limited);
                BridgeResolution resolution = resolve(request);
                writeResponse(out, operation, request.getAuth(), resolution);
                return;
            }
            if (operation == ProxyBridgeProtocol.OP_LIST_PLAYERS) {
                BridgeAuth auth = readAuth(in, limited);
                String signature = trimToEmpty(readUtf(in, limited, "signature"));
                BridgeAuth signedAuth = new BridgeAuth(auth.getServerId(), auth.getTimestamp(), auth.getNonce(), signature);
                writePlayersResponse(out, operation, signedAuth, listPlayers(signedAuth));
                return;
            }
            if (operation == ProxyBridgeProtocol.OP_TRANSFER_PLAYER) {
                TransferPlayerRequest request = readTransferPlayerRequest(in, limited);
                BridgeResolution resolution = transferPlayer(request);
                writeTransferResponse(out, operation, request.getAuth(), resolution);
                return;
            }
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "LmCoreWaterfallBridge 处理请求失败。", e);
        } finally {
            closeQuietly(client);
        }
    }

    private BridgeRequest readRequest(DataInputStream in, RequestInputStream limited) throws IOException {
        BridgeAuth auth = readAuth(in, limited);
        int listenPort = in.readInt();
        String explicitHost = trimToEmpty(readUtf(in, limited, "explicit host"));
        int size = in.readInt();
        if (size < 0 || size > config.getMaxAddressCandidates()) {
            throw new IOException("invalid address candidate size: " + size);
        }
        Set<String> candidates = new LinkedHashSet<String>();
        for (int i = 0; i < size; i++) {
            String candidate = normalize(readUtf(in, limited, "address candidate"));
            if (!candidate.isEmpty()) {
                candidates.add(candidate);
            }
        }
        String signature = trimToEmpty(readUtf(in, limited, "signature"));
        return new BridgeRequest(
                new BridgeAuth(auth.getServerId(), auth.getTimestamp(), auth.getNonce(), signature),
                listenPort,
                explicitHost,
                candidates
        );
    }

    private BridgeAuth readAuth(DataInputStream in, RequestInputStream limited) throws IOException {
        String serverId = trimToEmpty(readUtf(in, limited, "server id"));
        long timestamp = in.readLong();
        String nonce = trimToEmpty(readUtf(in, limited, "nonce"));
        return new BridgeAuth(serverId, timestamp, nonce, "");
    }

    private TransferPlayerRequest readTransferPlayerRequest(DataInputStream in,
                                                            RequestInputStream limited) throws IOException {
        BridgeAuth auth = readAuth(in, limited);
        String playerUuid = trimToEmpty(readUtf(in, limited, "player uuid"));
        String targetServerId = trimToEmpty(readUtf(in, limited, "target server id"));
        String signature = trimToEmpty(readUtf(in, limited, "signature"));
        return new TransferPlayerRequest(
                new BridgeAuth(auth.getServerId(), auth.getTimestamp(), auth.getNonce(), signature),
                playerUuid,
                targetServerId
        );
    }

    private String readUtf(DataInputStream in, RequestInputStream limited, String label) throws IOException {
        limited.checkDeadline();
        String value = in.readUTF();
        limited.checkDeadline();
        if (value.length() > config.getMaxStringLength()) {
            throw new IOException(label + " is too long");
        }
        return value;
    }

    private BridgeResolution resolve(BridgeRequest request) {
        BridgeResolution authFailure = authenticateResolve(request);
        if (authFailure != null) {
            return authFailure;
        }
        if (request.getListenPort() <= 0 || request.getListenPort() > 65535) {
            return BridgeResolution.failure("BAD_REQUEST", "invalid listen port " + request.getListenPort());
        }

        Set<String> requestedHosts = new LinkedHashSet<String>();
        Set<String> requestedIps = new LinkedHashSet<String>();
        addMatchTokens(requestedHosts, requestedIps, request.getExplicitHost());
        for (String candidate : request.getCandidates()) {
            addMatchTokens(requestedHosts, requestedIps, candidate);
        }

        Map.Entry<String, ServerInfo> entry = findServerEntry(request.getServerId());
        if (entry == null) {
            return BridgeResolution.failure("NOT_FOUND", "claimed server identity is not registered");
        }
        InetSocketAddress address = toInetSocketAddress(entry.getValue().getAddress());
        if (address == null || address.getPort() != request.getListenPort()) {
            return BridgeResolution.failure("NOT_FOUND", "claimed server identity does not match listener port");
        }
        ServerMatch match = new ServerMatch(entry.getKey(), config.resolveServerGroup(entry.getKey()), address);
        if (matchesHost(address, requestedHosts, requestedIps)) {
            return BridgeResolution.success(match.getServerId(), match.getServerGroup(), "OK", "matched by bound server identity " + match.describe());
        }
        if (config.isAllowUniquePortFallback()) {
            return BridgeResolution.success(match.getServerId(), match.getServerGroup(), "OK", "matched by bound server identity and port " + match.describe());
        }
        return BridgeResolution.failure("NOT_FOUND", "claimed server identity does not match host");
    }

    private boolean matchesHost(InetSocketAddress address, Set<String> requestedHosts, Set<String> requestedIps) {
        String host = normalize(address.getHostString());
        if (requestedHosts.contains(host) || requestedIps.contains(host)) {
            return true;
        }
        if (!config.isResolveHostnames()) {
            return false;
        }
        for (String resolved : resolveHostValues(host)) {
            if (requestedIps.contains(resolved) || requestedHosts.contains(resolved)) {
                return true;
            }
        }
        return false;
    }

    private void addMatchTokens(Set<String> requestedHosts, Set<String> requestedIps, String rawValue) {
        String normalized = normalize(rawValue);
        if (normalized.isEmpty()) {
            return;
        }
        requestedHosts.add(normalized);
        if (!config.isResolveHostnames()) {
            requestedIps.add(normalized);
            return;
        }
        Set<String> resolved = resolveHostValues(normalized);
        if (resolved.isEmpty()) {
            requestedIps.add(normalized);
            return;
        }
        requestedIps.addAll(resolved);
    }

    private Set<String> resolveHostValues(String host) {
        Set<String> values = new LinkedHashSet<String>();
        try {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            for (InetAddress address : addresses) {
                values.add(normalize(address.getHostAddress()));
                values.add(normalize(address.getHostName()));
                values.add(normalize(address.getCanonicalHostName()));
            }
        } catch (Exception ignored) {
        }
        return values;
    }

    private ExecutorService newWorkerPool() {
        return new ThreadPoolExecutor(
                config.getWorkerThreads(),
                config.getWorkerThreads(),
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<Runnable>(config.getWorkerQueueSize()),
                new ThreadFactory() {
                    private final AtomicInteger index = new AtomicInteger();

                    @Override
                    public Thread newThread(Runnable runnable) {
                        Thread thread = new Thread(runnable,
                                "LmCore-WaterfallBridge-Worker-" + index.incrementAndGet());
                        thread.setDaemon(true);
                        return thread;
                    }
                },
                new ThreadPoolExecutor.AbortPolicy()
        );
    }

    private void rejectOverloaded(Socket client) {
        closeQuietly(client);
        long count = rejectedRequests.incrementAndGet();
        if (count == 1L || count % 100L == 0L) {
            plugin.getLogger().warning("LmCoreWaterfallBridge worker queue overloaded, rejected requests=" + count);
        }
    }

    private void closeQuietly(Socket client) {
        if (client == null) {
            return;
        }
        try {
            client.close();
        } catch (IOException ignored) {
        }
    }

    private InetSocketAddress toInetSocketAddress(SocketAddress socketAddress) {
        return socketAddress instanceof InetSocketAddress ? (InetSocketAddress) socketAddress : null;
    }

    private void writeResponse(DataOutputStream out,
                               byte operation,
                               BridgeAuth auth,
                               BridgeResolution resolution) throws IOException {
        String secret = config.resolveSecretForServer(auth.getServerId());
        if (secret.isEmpty()) {
            return;
        }
        List<String> values = new ArrayList<String>(2);
        values.add(resolution.getServerId());
        values.add(resolution.getServerGroup());
        String signature = ProxyBridgeProtocol.signResponse(
                secret,
                operation,
                auth.getServerId(),
                auth.getTimestamp(),
                auth.getNonce(),
                resolution.isSuccess(),
                resolution.getCode(),
                resolution.getMessage(),
                values
        );
        out.writeInt(ProxyBridgeProtocol.MAGIC);
        out.writeByte(ProxyBridgeProtocol.VERSION);
        out.writeByte(operation);
        out.writeUTF(auth.getNonce());
        out.writeBoolean(resolution.isSuccess());
        out.writeUTF(resolution.getCode());
        out.writeUTF(resolution.getMessage());
        out.writeUTF(resolution.getServerId());
        out.writeUTF(resolution.getServerGroup());
        out.writeUTF(signature);
        out.flush();
    }

    private PlayerListResolution listPlayers(BridgeAuth auth) {
        AuthResult result = authenticateCommon(auth);
        if (!result.isSuccess()) {
            return PlayerListResolution.failure(result.getCode(), result.getMessage());
        }
        try {
            if (!ProxyBridgeProtocol.verifyListPlayers(
                    result.getSecret(),
                    auth.getServerId(),
                    auth.getTimestamp(),
                    auth.getNonce(),
                    auth.getSignature())) {
                return PlayerListResolution.failure("AUTH_FAILED", "invalid bridge request signature");
            }
        } catch (IOException exception) {
            return PlayerListResolution.failure("AUTH_FAILED", exception.getMessage());
        }
        AuthResult nonceResult = rememberNonce(auth);
        if (!nonceResult.isSuccess()) {
            return PlayerListResolution.failure(nonceResult.getCode(), nonceResult.getMessage());
        }

        List<PlayerDirectoryEntry> entries = new ArrayList<PlayerDirectoryEntry>();
        for (ProxiedPlayer player : plugin.getProxy().getPlayers()) {
            String serverId = "";
            if (player.getServer() != null && player.getServer().getInfo() != null) {
                serverId = player.getServer().getInfo().getName();
            }
            entries.add(new PlayerDirectoryEntry(player.getUniqueId().toString(), player.getName(), serverId));
        }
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
                return normalize(left.getPlayerId()).compareTo(normalize(right.getPlayerId()));
            }
        });
        return PlayerListResolution.success(entries);
    }

    private BridgeResolution transferPlayer(TransferPlayerRequest request) {
        BridgeResolution authFailure = authenticateTransferPlayer(request);
        if (authFailure != null) {
            return authFailure;
        }

        final UUID playerId;
        try {
            playerId = UUID.fromString(request.getPlayerUuid());
        } catch (IllegalArgumentException exception) {
            return BridgeResolution.failure("BAD_REQUEST", "invalid player uuid");
        }
        ProxiedPlayer player = plugin.getProxy().getPlayer(playerId);
        if (player == null || !player.isConnected()) {
            return BridgeResolution.failure("PLAYER_OFFLINE", "player is not connected to the proxy");
        }
        if (player.getServer() == null || player.getServer().getInfo() == null
                || !request.getAuth().getServerId().equalsIgnoreCase(player.getServer().getInfo().getName())) {
            return BridgeResolution.failure("SOURCE_MISMATCH", "requesting backend does not currently own the player connection");
        }
        Map.Entry<String, ServerInfo> targetEntry = findServerEntry(request.getTargetServerId());
        if (targetEntry == null) {
            return BridgeResolution.failure("TARGET_NOT_FOUND", "target server is not registered");
        }
        ServerInfo target = targetEntry.getValue();
        if (!target.canAccess(player)) {
            return BridgeResolution.failure("ACCESS_DENIED", "player does not have access to target server");
        }
        if (transferCoordinator == null) {
            return BridgeResolution.failure("TRANSFER_DISABLED", "proxy transfer coordinator is unavailable");
        }
        try {
            ProxyTransferCoordinator.RouteResult result = transferCoordinator.transfer(player, target).get(
                    ProxyTransferCoordinator.TARGET_PROBE_TIMEOUT_MS
                            + ProxyTransferCoordinator.TARGET_CONNECT_TIMEOUT_MS
                            + 1000L,
                    TimeUnit.MILLISECONDS
            );
            return result.isSuccess()
                    ? BridgeResolution.success("", "", result.getCode(), result.getMessage())
                    : BridgeResolution.failure(result.getCode(), result.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return BridgeResolution.failure("INTERRUPTED", "proxy transfer was interrupted");
        } catch (TimeoutException exception) {
            return BridgeResolution.failure("CONNECT_TIMEOUT", "proxy transfer did not complete in time");
        } catch (Exception exception) {
            return BridgeResolution.failure("TRANSFER_FAILED", safeMessage(exception));
        }
    }

    private void writeTransferResponse(DataOutputStream out,
                                       byte operation,
                                       BridgeAuth auth,
                                       BridgeResolution resolution) throws IOException {
        String secret = config.resolveSecretForServer(auth.getServerId());
        if (secret.isEmpty()) {
            return;
        }
        List<String> values = Collections.emptyList();
        String signature = ProxyBridgeProtocol.signResponse(
                secret,
                operation,
                auth.getServerId(),
                auth.getTimestamp(),
                auth.getNonce(),
                resolution.isSuccess(),
                resolution.getCode(),
                resolution.getMessage(),
                values
        );
        out.writeInt(ProxyBridgeProtocol.MAGIC);
        out.writeByte(ProxyBridgeProtocol.VERSION);
        out.writeByte(operation);
        out.writeUTF(auth.getNonce());
        out.writeBoolean(resolution.isSuccess());
        out.writeUTF(resolution.getCode());
        out.writeUTF(resolution.getMessage());
        out.writeInt(0);
        out.writeUTF(signature);
        out.flush();
    }

    private void writePlayersResponse(DataOutputStream out,
                                      byte operation,
                                      BridgeAuth auth,
                                      PlayerListResolution resolution) throws IOException {
        String secret = config.resolveSecretForServer(auth.getServerId());
        if (secret.isEmpty()) {
            return;
        }
        List<String> values = new ArrayList<String>(resolution.getEntries().size() * 3);
        for (PlayerDirectoryEntry entry : resolution.getEntries()) {
            values.add(entry.getPlayerId());
            values.add(entry.getPlayerName());
            values.add(entry.getServerId());
        }
        String signature = ProxyBridgeProtocol.signResponse(
                secret,
                operation,
                auth.getServerId(),
                auth.getTimestamp(),
                auth.getNonce(),
                resolution.isSuccess(),
                resolution.getCode(),
                resolution.getMessage(),
                values
        );
        out.writeInt(ProxyBridgeProtocol.MAGIC);
        out.writeByte(ProxyBridgeProtocol.VERSION);
        out.writeByte(operation);
        out.writeUTF(auth.getNonce());
        out.writeBoolean(resolution.isSuccess());
        out.writeUTF(resolution.getCode());
        out.writeUTF(resolution.getMessage());
        out.writeInt(resolution.getEntries().size());
        for (PlayerDirectoryEntry entry : resolution.getEntries()) {
            out.writeUTF(entry.getPlayerId());
            out.writeUTF(entry.getPlayerName());
            out.writeUTF(entry.getServerId());
        }
        out.writeUTF(signature);
        out.flush();
    }

    private BridgeResolution authenticateResolve(BridgeRequest request) {
        BridgeAuth auth = request.getAuth();
        AuthResult result = authenticateCommon(auth);
        if (!result.isSuccess()) {
            return BridgeResolution.failure(result.getCode(), result.getMessage());
        }
        try {
            if (!ProxyBridgeProtocol.verifyResolve(
                    result.getSecret(),
                    auth.getServerId(),
                    auth.getTimestamp(),
                    auth.getNonce(),
                    request.getListenPort(),
                    request.getExplicitHost(),
                    request.getCandidates(),
                    auth.getSignature())) {
                return BridgeResolution.failure("AUTH_FAILED", "invalid bridge request signature");
            }
        } catch (IOException exception) {
            return BridgeResolution.failure("AUTH_FAILED", exception.getMessage());
        }
        AuthResult nonceResult = rememberNonce(auth);
        if (!nonceResult.isSuccess()) {
            return BridgeResolution.failure(nonceResult.getCode(), nonceResult.getMessage());
        }
        return null;
    }

    private BridgeResolution authenticateTransferPlayer(TransferPlayerRequest request) {
        BridgeAuth auth = request.getAuth();
        AuthResult result = authenticateCommon(auth);
        if (!result.isSuccess()) {
            return BridgeResolution.failure(result.getCode(), result.getMessage());
        }
        if (request.getPlayerUuid().isEmpty() || request.getTargetServerId().isEmpty()) {
            return BridgeResolution.failure("BAD_REQUEST", "player uuid and target server id are required");
        }
        try {
            if (!ProxyBridgeProtocol.verifyTransferPlayer(
                    result.getSecret(),
                    auth.getServerId(),
                    auth.getTimestamp(),
                    auth.getNonce(),
                    request.getPlayerUuid(),
                    request.getTargetServerId(),
                    auth.getSignature())) {
                return BridgeResolution.failure("AUTH_FAILED", "invalid bridge request signature");
            }
        } catch (IOException exception) {
            return BridgeResolution.failure("AUTH_FAILED", exception.getMessage());
        }
        AuthResult nonceResult = rememberNonce(auth);
        if (!nonceResult.isSuccess()) {
            return BridgeResolution.failure(nonceResult.getCode(), nonceResult.getMessage());
        }
        return null;
    }

    private AuthResult authenticateCommon(BridgeAuth auth) {
        String serverId = trimToEmpty(auth == null ? null : auth.getServerId());
        if (serverId.isEmpty()) {
            return AuthResult.failure("AUTH_FAILED", "server id is required");
        }
        String secret = config.resolveSecretForServer(serverId);
        if (secret.isEmpty()) {
            return AuthResult.failure("AUTH_FAILED", "server secret is not configured");
        }
        String nonce = trimToEmpty(auth.getNonce());
        if (nonce.isEmpty()) {
            return AuthResult.failure("AUTH_FAILED", "nonce is required");
        }
        long now = System.currentTimeMillis();
        long skew = Math.abs(now - auth.getTimestamp());
        if (skew > config.getAuthTimestampSkewMs()) {
            return AuthResult.failure("AUTH_FAILED", "request timestamp is outside allowed skew");
        }
        return AuthResult.success(secret);
    }

    private AuthResult rememberNonce(BridgeAuth auth) {
        boolean accepted = nonceCache.mark(
                auth.getServerId(),
                auth.getNonce(),
                System.currentTimeMillis(),
                config.getAuthNonceTtlMs()
        );
        return accepted
                ? AuthResult.success("")
                : AuthResult.failure("AUTH_REPLAY", "bridge request nonce was already used");
    }

    private Map.Entry<String, ServerInfo> findServerEntry(String serverId) {
        String normalized = trimToEmpty(serverId);
        if (normalized.isEmpty()) {
            return null;
        }
        for (Map.Entry<String, ServerInfo> entry : plugin.getProxy().getServers().entrySet()) {
            if (normalized.equals(entry.getKey())) {
                return entry;
            }
        }
        for (Map.Entry<String, ServerInfo> entry : plugin.getProxy().getServers().entrySet()) {
            if (normalized.equalsIgnoreCase(entry.getKey())) {
                return entry;
            }
        }
        return null;
    }

    private String normalize(String value) {
        return trimToEmpty(value).toLowerCase();
    }

    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        return message == null || message.trim().isEmpty()
                ? (throwable == null ? "unknown" : throwable.getClass().getSimpleName())
                : message;
    }

    static final class RequestInputStream extends FilterInputStream {
        private final int maxBytes;
        private final long deadlineNanos;
        private int bytesRead;

        RequestInputStream(InputStream in, int maxBytes, long deadlineNanos) {
            super(in);
            this.maxBytes = Math.max(1, maxBytes);
            this.deadlineNanos = deadlineNanos;
        }

        @Override
        public int read() throws IOException {
            checkDeadline();
            int value = super.read();
            if (value >= 0) {
                addBytes(1);
            }
            checkDeadline();
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            checkDeadline();
            int count = super.read(buffer, offset, length);
            if (count > 0) {
                addBytes(count);
            }
            checkDeadline();
            return count;
        }

        void checkDeadline() throws IOException {
            if (System.nanoTime() > deadlineNanos) {
                throw new IOException("request deadline exceeded");
            }
        }

        private void addBytes(int count) throws IOException {
            bytesRead += count;
            if (bytesRead > maxBytes) {
                throw new IOException("request frame is too large");
            }
        }
    }

    static final class ReplayNonceCache {
        private final ConcurrentMap<String, Long> nonces = new ConcurrentHashMap<String, Long>();

        boolean mark(String serverId, String nonce, long nowMillis, long ttlMillis) {
            purge(nowMillis);
            String key = trimToEmptyStatic(serverId) + '\u0000' + trimToEmptyStatic(nonce);
            if (key.length() <= 1) {
                return false;
            }
            long expiresAt = nowMillis + Math.max(1L, ttlMillis);
            Long previous = nonces.putIfAbsent(key, Long.valueOf(expiresAt));
            if (previous == null) {
                return true;
            }
            if (previous.longValue() <= nowMillis && nonces.replace(key, previous, Long.valueOf(expiresAt))) {
                return true;
            }
            return false;
        }

        private void purge(long nowMillis) {
            for (Map.Entry<String, Long> entry : nonces.entrySet()) {
                if (entry.getValue().longValue() <= nowMillis) {
                    nonces.remove(entry.getKey(), entry.getValue());
                }
            }
        }

        private static String trimToEmptyStatic(String value) {
            return value == null ? "" : value.trim();
        }
    }

    private static final class BridgeAuth {
        private final String serverId;
        private final long timestamp;
        private final String nonce;
        private final String signature;

        private BridgeAuth(String serverId, long timestamp, String nonce, String signature) {
            this.serverId = serverId == null ? "" : serverId;
            this.timestamp = timestamp;
            this.nonce = nonce == null ? "" : nonce;
            this.signature = signature == null ? "" : signature;
        }

        private String getServerId() {
            return serverId;
        }

        private long getTimestamp() {
            return timestamp;
        }

        private String getNonce() {
            return nonce;
        }

        private String getSignature() {
            return signature;
        }
    }

    private static final class BridgeRequest {
        private final BridgeAuth auth;
        private final int listenPort;
        private final String explicitHost;
        private final Set<String> candidates;

        private BridgeRequest(BridgeAuth auth, int listenPort, String explicitHost, Set<String> candidates) {
            this.auth = auth;
            this.listenPort = listenPort;
            this.explicitHost = explicitHost;
            this.candidates = candidates;
        }

        public BridgeAuth getAuth() {
            return auth;
        }

        public String getServerId() {
            return auth == null ? "" : auth.getServerId();
        }

        public int getListenPort() {
            return listenPort;
        }

        public String getExplicitHost() {
            return explicitHost;
        }

        public Set<String> getCandidates() {
            return candidates;
        }
    }

    private static final class TransferPlayerRequest {
        private final BridgeAuth auth;
        private final String playerUuid;
        private final String targetServerId;

        private TransferPlayerRequest(BridgeAuth auth, String playerUuid, String targetServerId) {
            this.auth = auth;
            this.playerUuid = playerUuid == null ? "" : playerUuid;
            this.targetServerId = targetServerId == null ? "" : targetServerId;
        }

        private BridgeAuth getAuth() {
            return auth;
        }

        private String getPlayerUuid() {
            return playerUuid;
        }

        private String getTargetServerId() {
            return targetServerId;
        }
    }

    private static final class AuthResult {
        private final boolean success;
        private final String code;
        private final String message;
        private final String secret;

        private AuthResult(boolean success, String code, String message, String secret) {
            this.success = success;
            this.code = code == null ? "AUTH_FAILED" : code;
            this.message = message == null ? "" : message;
            this.secret = secret == null ? "" : secret;
        }

        private static AuthResult success(String secret) {
            return new AuthResult(true, "OK", "success", secret);
        }

        private static AuthResult failure(String code, String message) {
            return new AuthResult(false, code, message, "");
        }

        private boolean isSuccess() {
            return success;
        }

        private String getCode() {
            return code;
        }

        private String getMessage() {
            return message;
        }

        private String getSecret() {
            return secret;
        }
    }

    private static final class BridgeResolution {
        private final boolean success;
        private final String code;
        private final String message;
        private final String serverId;
        private final String serverGroup;

        private BridgeResolution(boolean success, String code, String message, String serverId, String serverGroup) {
            this.success = success;
            this.code = code;
            this.message = message == null ? "" : message;
            this.serverId = serverId == null ? "" : serverId;
            this.serverGroup = serverGroup == null ? "" : serverGroup;
        }

        public static BridgeResolution success(String serverId, String serverGroup, String code, String message) {
            return new BridgeResolution(true, code, message, serverId, serverGroup);
        }

        public static BridgeResolution failure(String code, String message) {
            return new BridgeResolution(false, code, message, "", "");
        }

        public boolean isSuccess() {
            return success;
        }

        public String getCode() {
            return code;
        }

        public String getMessage() {
            return message;
        }

        public String getServerId() {
            return serverId;
        }

        public String getServerGroup() {
            return serverGroup;
        }
    }

    private static final class ServerMatch {
        private final String serverId;
        private final String serverGroup;
        private final InetSocketAddress address;

        private ServerMatch(String serverId, String serverGroup, InetSocketAddress address) {
            this.serverId = serverId;
            this.serverGroup = serverGroup == null || serverGroup.trim().isEmpty() ? serverId : serverGroup;
            this.address = address;
        }

        public String getServerId() {
            return serverId;
        }

        public String getServerGroup() {
            return serverGroup;
        }

        public String describe() {
            return serverId + "(" + address.getHostString() + ":" + address.getPort() + ")";
        }
    }

    private static final class PlayerDirectoryEntry {
        private final String playerId;
        private final String playerName;
        private final String serverId;

        private PlayerDirectoryEntry(String playerId, String playerName, String serverId) {
            this.playerId = playerId == null ? "" : playerId;
            this.playerName = playerName == null ? "" : playerName;
            this.serverId = serverId == null ? "" : serverId;
        }

        public String getPlayerId() {
            return playerId;
        }

        public String getPlayerName() {
            return playerName;
        }

        public String getServerId() {
            return serverId;
        }
    }

    private static final class PlayerListResolution {
        private final boolean success;
        private final String code;
        private final String message;
        private final List<PlayerDirectoryEntry> entries;

        private PlayerListResolution(boolean success, String code, String message, List<PlayerDirectoryEntry> entries) {
            this.success = success;
            this.code = code == null ? "UNKNOWN" : code;
            this.message = message == null ? "" : message;
            this.entries = entries == null ? Collections.<PlayerDirectoryEntry>emptyList() : entries;
        }

        public static PlayerListResolution success(List<PlayerDirectoryEntry> entries) {
            return new PlayerListResolution(true, "OK", "success", entries);
        }

        public static PlayerListResolution failure(String code, String message) {
            return new PlayerListResolution(false, code, message, Collections.<PlayerDirectoryEntry>emptyList());
        }

        public boolean isSuccess() {
            return success;
        }

        public String getCode() {
            return code;
        }

        public String getMessage() {
            return message;
        }

        public List<PlayerDirectoryEntry> getEntries() {
            return entries;
        }
    }
}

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
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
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
import java.util.logging.Level;

public final class ProxyIdentityBridgeServer {
    private static final int PROTOCOL_MAGIC = 0x4C4D4342;
    private static final byte PROTOCOL_VERSION = 2;
    private static final byte OP_RESOLVE_SERVER = 1;
    private static final byte OP_LIST_PLAYERS = 2;

    private final LmCoreWaterfallBridgePlugin plugin;
    private final ProxyBridgeConfig config;

    private volatile boolean running;
    private volatile ServerSocket serverSocket;
    private volatile Thread acceptThread;
    private volatile ExecutorService workers;
    private final AtomicLong rejectedRequests = new AtomicLong();

    public ProxyIdentityBridgeServer(LmCoreWaterfallBridgePlugin plugin, ProxyBridgeConfig config) {
        this.plugin = plugin;
        this.config = config;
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
            if (magic != PROTOCOL_MAGIC) {
                writeResponse(out, BridgeResolution.failure("BAD_REQUEST", "unexpected protocol magic"));
                return;
            }
            byte version = in.readByte();
            if (version != PROTOCOL_VERSION) {
                writeResponse(out, BridgeResolution.failure("BAD_REQUEST", "unsupported protocol version " + version));
                return;
            }
            byte operation = in.readByte();
            if (operation == OP_RESOLVE_SERVER) {
                BridgeRequest request = readRequest(in, limited);
                BridgeResolution resolution = resolve(request);
                writeResponse(out, resolution);
                return;
            }
            if (operation == OP_LIST_PLAYERS) {
                String sharedSecret = trimToEmpty(readUtf(in, limited, "shared secret"));
                writePlayersResponse(out, listPlayers(sharedSecret));
                return;
            }
            writeResponse(out, BridgeResolution.failure("BAD_REQUEST", "unsupported operation " + operation));
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "LmCoreWaterfallBridge 处理请求失败。", e);
        } finally {
            closeQuietly(client);
        }
    }

    private BridgeRequest readRequest(DataInputStream in, RequestInputStream limited) throws IOException {
        String sharedSecret = trimToEmpty(readUtf(in, limited, "shared secret"));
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
        return new BridgeRequest(sharedSecret, listenPort, explicitHost, candidates);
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
        if (!matchesSharedSecret(request.getSharedSecret())) {
            return BridgeResolution.failure("AUTH_FAILED", "shared secret mismatch");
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

        List<ServerMatch> hostMatches = new ArrayList<ServerMatch>();
        List<ServerMatch> portMatches = new ArrayList<ServerMatch>();

        for (Map.Entry<String, ServerInfo> entry : plugin.getProxy().getServers().entrySet()) {
            InetSocketAddress address = toInetSocketAddress(entry.getValue().getAddress());
            if (address == null || address.getPort() != request.getListenPort()) {
                continue;
            }

            ServerMatch match = new ServerMatch(entry.getKey(), config.resolveServerGroup(entry.getKey()), address);
            portMatches.add(match);
            if (matchesHost(address, requestedHosts, requestedIps)) {
                hostMatches.add(match);
            }
        }

        if (hostMatches.size() == 1) {
            ServerMatch match = hostMatches.get(0);
            return BridgeResolution.success(match.getServerId(), match.getServerGroup(), "OK", "matched by host " + match.describe());
        }
        if (hostMatches.size() > 1) {
            return BridgeResolution.failure("AMBIGUOUS", "multiple servers matched host: " + describe(hostMatches));
        }
        if (config.isAllowUniquePortFallback() && portMatches.size() == 1) {
            ServerMatch match = portMatches.get(0);
            return BridgeResolution.success(match.getServerId(), match.getServerGroup(), "OK", "matched by unique port " + match.describe());
        }
        if (portMatches.size() > 1) {
            return BridgeResolution.failure("AMBIGUOUS", "multiple servers share port " + request.getListenPort()
                    + ": " + describe(portMatches));
        }
        return BridgeResolution.failure("NOT_FOUND", "no Waterfall server matched port " + request.getListenPort());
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

    private void writeResponse(DataOutputStream out, BridgeResolution resolution) throws IOException {
        out.writeInt(PROTOCOL_MAGIC);
        out.writeByte(PROTOCOL_VERSION);
        out.writeBoolean(resolution.isSuccess());
        out.writeUTF(resolution.getCode());
        out.writeUTF(resolution.getMessage());
        out.writeUTF(resolution.getServerId());
        out.writeUTF(resolution.getServerGroup());
        out.flush();
    }

    private PlayerListResolution listPlayers(String sharedSecret) {
        if (!matchesSharedSecret(sharedSecret)) {
            return PlayerListResolution.failure("AUTH_FAILED", "shared secret mismatch");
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

    private void writePlayersResponse(DataOutputStream out, PlayerListResolution resolution) throws IOException {
        out.writeInt(PROTOCOL_MAGIC);
        out.writeByte(PROTOCOL_VERSION);
        out.writeBoolean(resolution.isSuccess());
        out.writeUTF(resolution.getCode());
        out.writeUTF(resolution.getMessage());
        out.writeInt(resolution.getEntries().size());
        for (PlayerDirectoryEntry entry : resolution.getEntries()) {
            out.writeUTF(entry.getPlayerId());
            out.writeUTF(entry.getPlayerName());
            out.writeUTF(entry.getServerId());
        }
        out.flush();
    }

    private String describe(List<ServerMatch> matches) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < matches.size(); i++) {
            if (i > 0) {
                builder.append(", ");
            }
            builder.append(matches.get(i).describe());
        }
        return builder.toString();
    }

    private String normalize(String value) {
        return trimToEmpty(value).toLowerCase();
    }

    private boolean matchesSharedSecret(String candidate) {
        return constantTimeEquals(bytes(config.getSharedSecret()), bytes(trimToEmpty(candidate)));
    }

    private boolean constantTimeEquals(byte[] expected, byte[] actual) {
        if (expected == null) {
            expected = new byte[0];
        }
        if (actual == null) {
            actual = new byte[0];
        }
        int diff = expected.length ^ actual.length;
        for (int i = 0; i < expected.length; i++) {
            byte actualByte = i < actual.length ? actual[i] : 0;
            diff |= expected[i] ^ actualByte;
        }
        return diff == 0;
    }

    private byte[] bytes(String value) {
        return (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
    }

    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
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

    private static final class BridgeRequest {
        private final String sharedSecret;
        private final int listenPort;
        private final String explicitHost;
        private final Set<String> candidates;

        private BridgeRequest(String sharedSecret, int listenPort, String explicitHost, Set<String> candidates) {
            this.sharedSecret = sharedSecret;
            this.listenPort = listenPort;
            this.explicitHost = explicitHost;
            this.candidates = candidates;
        }

        public String getSharedSecret() {
            return sharedSecret;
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

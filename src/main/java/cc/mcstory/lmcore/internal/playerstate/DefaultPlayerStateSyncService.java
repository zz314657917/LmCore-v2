package cc.mcstory.lmcore.internal.playerstate;

import cc.mcstory.lmcore.api.DatabaseRegistryService;
import cc.mcstory.lmcore.api.DatabaseService;
import cc.mcstory.lmcore.api.JsonService;
import cc.mcstory.lmcore.api.PlayerStateHandle;
import cc.mcstory.lmcore.api.PlayerStateLoadState;
import cc.mcstory.lmcore.api.PlayerStateSaveResult;
import cc.mcstory.lmcore.api.PlayerStateStore;
import cc.mcstory.lmcore.api.PlayerStateSyncOptions;
import cc.mcstory.lmcore.api.PlayerStateSyncService;
import cc.mcstory.lmcore.api.RedisEventEnvelope;
import cc.mcstory.lmcore.api.RedisEventService;
import cc.mcstory.lmcore.api.RedisSubscription;
import cc.mcstory.lmcore.api.ServerIdentityService;
import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;

public final class DefaultPlayerStateSyncService implements PlayerStateSyncService {
    private static final String PLAYER_STATE_TOPIC = "lmcore.player-state.changed";
    private static final String PLAYER_STATE_HANDOFF_TOPIC = "lmcore.player-state.handoff";
    private static final long HANDOFF_POLL_INTERVAL_MILLIS = 100L;
    private static final long LEASE_HEARTBEAT_INTERVAL_TICKS = 100L;
    private static final int DEFAULT_WORKER_THREADS = 2;
    private static final int MAX_WORKER_THREADS = 16;
    private static final int EXECUTOR_QUEUE_CAPACITY = 1024;
    private static final int DEFAULT_SQL_QUERY_TIMEOUT_SECONDS = 5;
    private static final int DEFAULT_TRANSFER_REAPER_INTERVAL_SECONDS = 30;
    private static final boolean DEFAULT_SCHEMA_AUTO_MIGRATE = true;
    private static final String SESSION_TABLE = "lmcore_player_state_session";
    private static final String REVISION_TABLE = "lmcore_player_state_revision";
    private static final String TRANSFER_TABLE = "lmcore_player_state_transfer";
    private static final String[] SESSION_COLUMNS = new String[]{
            "plugin_key", "state_key", "player_uuid", "session_id", "owner_server_id",
            "load_state", "acquired_at", "touched_at", "lease_epoch", "transfer_id"
    };
    private static final String[] REVISION_COLUMNS = new String[]{
            "plugin_key", "state_key", "player_uuid", "revision", "updated_at",
            "updated_by_server", "updated_by_session"
    };
    private static final String[] TRANSFER_COLUMNS = new String[]{
            "plugin_key", "state_key", "transfer_id", "player_uuid", "source_server_id",
            "target_server_id", "state", "fencing_token", "requested_at", "deadline_at",
            "prepared_at", "committed_at", "error_code"
    };
    private static final String[] SESSION_PRIMARY_KEY = new String[]{"plugin_key", "state_key", "player_uuid"};
    private static final String[] REVISION_PRIMARY_KEY = new String[]{"plugin_key", "state_key", "player_uuid"};
    private static final String[] TRANSFER_PRIMARY_KEY = new String[]{"plugin_key", "state_key", "transfer_id"};

    private final Plugin corePlugin;
    private final Logger logger;
    private final DatabaseRegistryService databases;
    private final ServerIdentityService serverIdentity;
    private final RedisEventService redis;
    private final JsonService json;
    private final ThreadPoolExecutor executor;
    private final BooleanSupplier primaryThreadChecker;
    private final AtomicInteger workerCounter = new AtomicInteger();
    private final ConcurrentMap<String, StateHandleImpl<?>> handles = new ConcurrentHashMap<String, StateHandleImpl<?>>();
    private final ConcurrentMap<String, Boolean> coordinatorTablesReady = new ConcurrentHashMap<String, Boolean>();
    private final Object coordinatorTablesLock = new Object();
    private volatile long defaultHandoffWaitMillis = PlayerStateSyncOptions.DEFAULT_HANDOFF_WAIT_MILLIS;
    private volatile long defaultSessionLeaseMillis = PlayerStateSyncOptions.DEFAULT_SESSION_LEASE_MILLIS;
    private volatile int queryTimeoutSeconds = DEFAULT_SQL_QUERY_TIMEOUT_SECONDS;
    private volatile int transferReaperIntervalSeconds = DEFAULT_TRANSFER_REAPER_INTERVAL_SECONDS;
    private volatile boolean schemaAutoMigrate = DEFAULT_SCHEMA_AUTO_MIGRATE;
    private volatile TransferDiagnostics transferDiagnostics = TransferDiagnostics.empty();
    private volatile RedisSubscription redisSubscription;
    private volatile RedisSubscription handoffSubscription;
    private volatile BukkitTask heartbeatTask;
    private volatile BukkitTask transferReaperTask;

    public DefaultPlayerStateSyncService(Plugin corePlugin,
                                         DatabaseRegistryService databases,
                                         ServerIdentityService serverIdentity,
                                         RedisEventService redis,
                                         JsonService json) {
        this(corePlugin, databases, serverIdentity, redis, json, new BooleanSupplier() {
            @Override
            public boolean getAsBoolean() {
                return isPrimaryThreadSafe();
            }
        });
    }

    DefaultPlayerStateSyncService(Plugin corePlugin,
                                  DatabaseRegistryService databases,
                                  ServerIdentityService serverIdentity,
                                  RedisEventService redis,
                                  JsonService json,
                                  BooleanSupplier primaryThreadChecker) {
        if (corePlugin == null) {
            throw new IllegalArgumentException("corePlugin is null");
        }
        if (databases == null) {
            throw new IllegalArgumentException("databases is null");
        }
        if (serverIdentity == null) {
            throw new IllegalArgumentException("serverIdentity is null");
        }
        if (json == null) {
            throw new IllegalArgumentException("json is null");
        }
        this.corePlugin = corePlugin;
        this.logger = corePlugin.getLogger();
        this.databases = databases;
        this.serverIdentity = serverIdentity;
        this.redis = redis;
        this.json = json;
        this.primaryThreadChecker = primaryThreadChecker == null ? new BooleanSupplier() {
            @Override
            public boolean getAsBoolean() {
                return false;
            }
        } : primaryThreadChecker;
        this.executor = new ThreadPoolExecutor(
                DEFAULT_WORKER_THREADS,
                DEFAULT_WORKER_THREADS,
                0L,
                TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<Runnable>(EXECUTOR_QUEUE_CAPACITY),
                new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable runnable) {
                        Thread thread = new Thread(runnable, "LmCore-PlayerStateSync-" + workerCounter.incrementAndGet());
                        thread.setDaemon(true);
                        return thread;
                    }
                }
        );
        subscribeRedis();
        startLeaseHeartbeat();
    }

    @Override
    public <T> PlayerStateHandle<T> register(Plugin owner, PlayerStateStore<T> store, PlayerStateSyncOptions options) {
        if (owner == null) {
            throw new IllegalArgumentException("owner is null");
        }
        if (store == null) {
            throw new IllegalArgumentException("store is null");
        }
        if (options == null) {
            throw new IllegalArgumentException("options is null");
        }

        String pluginKey = owner.getDescription().getName();
        String storeStateKey = requireValue(store.stateKey(), "store.stateKey");
        String optionStateKey = requireValue(options.stateKey(), "options.stateKey");
        if (!storeStateKey.equals(optionStateKey)) {
            throw new IllegalArgumentException("stateKey mismatch: store=" + storeStateKey + ", options=" + optionStateKey);
        }
        if (!options.explicitTimings()) {
            options = options.withTimings(defaultHandoffWaitMillis, defaultSessionLeaseMillis);
        }

        String handleKey = handleKey(pluginKey, storeStateKey);
        StateHandleImpl<T> handle = new StateHandleImpl<T>(pluginKey, store, options);
        StateHandleImpl<?> previous = handles.putIfAbsent(handleKey, handle);
        if (previous != null) {
            throw new IllegalStateException("PlayerStateHandle already registered: " + handleKey);
        }

        try {
            handle.validateRegistration();
            return handle;
        } catch (RuntimeException exception) {
            handles.remove(handleKey, handle);
            throw exception;
        }
    }

    public void reload(FileConfiguration config) {
        if (config == null) {
            defaultHandoffWaitMillis = PlayerStateSyncOptions.DEFAULT_HANDOFF_WAIT_MILLIS;
            defaultSessionLeaseMillis = PlayerStateSyncOptions.DEFAULT_SESSION_LEASE_MILLIS;
            queryTimeoutSeconds = DEFAULT_SQL_QUERY_TIMEOUT_SECONDS;
            schemaAutoMigrate = DEFAULT_SCHEMA_AUTO_MIGRATE;
            configureWorkerThreads(DEFAULT_WORKER_THREADS);
            transferReaperIntervalSeconds = DEFAULT_TRANSFER_REAPER_INTERVAL_SECONDS;
            configureTransferReaper();
            return;
        }
        defaultHandoffWaitMillis = positiveLong(
                config.getLong("player-state.handoff-wait-ms", PlayerStateSyncOptions.DEFAULT_HANDOFF_WAIT_MILLIS),
                PlayerStateSyncOptions.DEFAULT_HANDOFF_WAIT_MILLIS
        );
        defaultSessionLeaseMillis = positiveLong(
                config.getLong("player-state.session-lease-ms", PlayerStateSyncOptions.DEFAULT_SESSION_LEASE_MILLIS),
                PlayerStateSyncOptions.DEFAULT_SESSION_LEASE_MILLIS
        );
        queryTimeoutSeconds = Math.max(0, config.getInt(
                "player-state.sql-query-timeout-seconds",
                DEFAULT_SQL_QUERY_TIMEOUT_SECONDS
        ));
        schemaAutoMigrate = config.getBoolean("player-state.schema-auto-migrate", DEFAULT_SCHEMA_AUTO_MIGRATE);
        configureWorkerThreads(config.getInt("player-state.worker-threads", DEFAULT_WORKER_THREADS));
        transferReaperIntervalSeconds = Math.max(0, config.getInt(
                "player-state.transfer-reaper-interval-seconds",
                DEFAULT_TRANSFER_REAPER_INTERVAL_SECONDS
        ));
        configureTransferReaper();
    }

    @Override
    public String statusMessage() {
        int registeredHandles = 0;
        int ready = 0;
        int loading = 0;
        int dirty = 0;
        int stale = 0;
        int redisHandles = 0;
        for (StateHandleImpl<?> handle : handles.values()) {
            registeredHandles++;
            ready += handle.count(PlayerStateLoadState.READY);
            loading += handle.count(PlayerStateLoadState.LOADING);
            stale += handle.count(PlayerStateLoadState.STALE);
            dirty += handle.dirtyCount();
            if (handle.options.enableRedisInvalidation()) {
                redisHandles++;
            }
        }
        return "registered-handles=" + registeredHandles
                + ", ready=" + ready
                + ", loading=" + loading
                + ", stale=" + stale
                + ", dirty=" + dirty
                + ", worker-threads=" + executor.getCorePoolSize()
                + ", active-tasks=" + executor.getActiveCount()
                + ", pending-tasks=" + executor.getQueue().size()
                + ", queue-remaining=" + executor.getQueue().remainingCapacity()
                + ", sql-timeout-seconds=" + queryTimeoutSeconds
                + ", schema-auto-migrate=" + schemaAutoMigrate
                + ", transfer-reaper-interval-seconds=" + transferReaperIntervalSeconds
                + ", redis-handles=" + redisHandles;
    }

    @Override
    public List<String> statusLines() {
        List<String> lines = new ArrayList<String>();
        lines.add("详细状态: " + statusMessage());
        lines.add("Redis 广播 topic: " + PLAYER_STATE_TOPIC + ", handoff-topic: " + PLAYER_STATE_HANDOFF_TOPIC
                + ", service=" + (redis == null ? "missing" : redis.statusMessage()));
        lines.add("Transfer intents: " + transferDiagnostics.describe());
        lines.add("风险提示: " + riskSummary());
        return lines;
    }

    @Override
    public List<String> playerStatusLines(UUID playerId) {
        if (playerId == null) {
            throw new IllegalArgumentException("playerId is null");
        }
        List<String> lines = new ArrayList<String>();
        if (handles.isEmpty()) {
            lines.add("未注册玩家状态 handle。");
            return lines;
        }
        for (StateHandleImpl<?> handle : handles.values()) {
            try {
                lines.add(handle.playerStatusLine(playerId));
            } catch (Exception exception) {
                lines.add(handle.pluginKey + "/" + handle.stateKey() + " diagnostics-error=" + safeMessage(exception));
            }
        }
        return lines;
    }

    @Override
    public List<String> playerTransferLines(UUID playerId, int limit) {
        if (playerId == null) {
            throw new IllegalArgumentException("playerId is null");
        }
        int actualLimit = Math.max(1, Math.min(limit, 50));
        List<String> lines = new ArrayList<String>();
        Map<String, StateHandleImpl<?>> databaseHandles = new LinkedHashMap<String, StateHandleImpl<?>>();
        for (StateHandleImpl<?> handle : handles.values()) {
            DatabaseService database = handle.databaseService();
            if (database == null || !database.isAvailable()) {
                continue;
            }
            databaseHandles.putIfAbsent(handle.coordinatorKey(database), handle);
        }
        if (databaseHandles.isEmpty()) {
            lines.add("没有可查询的玩家状态数据库。");
            return lines;
        }
        for (StateHandleImpl<?> handle : databaseHandles.values()) {
            try {
                DatabaseService database = handle.databaseService();
                handle.ensureCoordinatorTables(database);
                try (Connection connection = handle.openConnection(database)) {
                    for (PlayerStateTransferIntent intent : PlayerStateTransferIntentStore.listByPlayer(connection, playerId, actualLimit)) {
                        lines.add("plugin=" + intent.pluginKey()
                                + ", state-key=" + intent.stateKey()
                                + ", transfer=" + intent.transferId()
                                + ", source=" + intent.sourceServerId()
                                + ", target=" + intent.targetServerId()
                                + ", state=" + intent.state()
                                + ", requested-at=" + intent.requestedAt()
                                + ", deadline-at=" + intent.deadlineAt()
                                + ", prepared-at=" + valueOrDash(intent.preparedAt())
                                + ", committed-at=" + valueOrDash(intent.committedAt())
                                + ", error=" + valueOrDash(intent.errorCode()));
                    }
                }
            } catch (Exception exception) {
                lines.add("transfer diagnostics-error=" + handle.pluginKey + "/" + handle.stateKey() + ": " + safeMessage(exception));
            }
        }
        if (lines.isEmpty()) {
            lines.add("没有找到该玩家的 transfer intent。");
        }
        return lines;
    }

    @Override
    public int runTransferReaper() {
        return reapExpiredTransfers();
    }

    @Override
    public List<String> schemaLines() {
        List<String> lines = new ArrayList<String>();
        DatabaseService database = databases.database();
        if (database == null || !database.isAvailable()) {
            lines.add("database=unavailable");
            return lines;
        }
        lines.add("database=" + database.jdbcUrl() + ", driver=" + database.driverClassName()
                + ", auto-migrate=" + schemaAutoMigrate);
        try (Connection connection = database.getConnection()) {
            SchemaReport report = inspectCoordinatorSchema(connection);
            lines.addAll(report.lines);
            lines.add(report.valid() ? "result=OK" : "result=INVALID " + report.problemSummary());
        } catch (Exception exception) {
            lines.add("schema diagnostics-error=" + safeMessage(exception));
        }
        return lines;
    }

    @Override
    public boolean releaseAll(UUID playerId, boolean flushFirst, long timeoutMillis) {
        if (playerId == null) {
            throw new IllegalArgumentException("playerId is null");
        }
        boolean success = true;
        for (StateHandleImpl<?> handle : handles.values()) {
            if (!handle.release(playerId, flushFirst, timeoutMillis)) {
                success = false;
            }
        }
        return success;
    }

    @Override
    public boolean prepareTransfer(UUID playerId,
                                   String transferId,
                                   String targetServerId,
                                   long deadlineAt,
                                   long timeoutMillis) {
        return prepareTransfer(playerId, transferId, transferId, targetServerId, deadlineAt, timeoutMillis);
    }

    @Override
    public boolean prepareTransfer(UUID playerId,
                                   String transferId,
                                   String fencingToken,
                                   String targetServerId,
                                   long deadlineAt,
                                   long timeoutMillis) {
        if (playerId == null) {
            throw new IllegalArgumentException("playerId is null");
        }
        String actualTransferId = requireValue(transferId, "transferId");
        String actualFencingToken = requireValue(fencingToken, "fencingToken");
        String actualTargetServerId = requireValue(targetServerId, "targetServerId");
        List<StateHandleImpl<?>> prepared = new ArrayList<StateHandleImpl<?>>();
        boolean success = true;
        for (StateHandleImpl<?> handle : handles.values()) {
            if (handle.prepareTransfer(playerId, actualTransferId, actualFencingToken, actualTargetServerId, deadlineAt, timeoutMillis)) {
                prepared.add(handle);
                continue;
            }
            success = false;
            break;
        }
        if (success) {
            for (StateHandleImpl<?> handle : prepared) {
                handle.completePreparedTransfer(playerId);
            }
            return true;
        }
        for (StateHandleImpl<?> handle : prepared) {
            handle.cancelPreparedTransfer(playerId, actualTransferId);
        }
        for (StateHandleImpl<?> handle : handles.values()) {
            handle.markTransferIntentFailed(actualTransferId, "PREPARE_FAILED");
        }
        return false;
    }

    public void shutdown() {
        if (redisSubscription != null) {
            redisSubscription.close();
            redisSubscription = null;
        }
        if (handoffSubscription != null) {
            handoffSubscription.close();
            handoffSubscription = null;
        }
        stopLeaseHeartbeat();
        stopTransferReaper();
        coordinatorTablesReady.clear();
        for (StateHandleImpl<?> handle : handles.values()) {
            handle.clearLocalState();
        }
        handles.clear();
        executor.shutdownNow();
    }

    void heartbeatAllSessions() {
        for (StateHandleImpl<?> handle : handles.values()) {
            handle.heartbeatActiveSessions();
        }
    }

    int reapExpiredTransfers() {
        long now = System.currentTimeMillis();
        int expired = 0;
        int scannedDatabases = 0;
        String lastError = "none";
        TransferDiagnostics aggregate = TransferDiagnostics.emptyMutable();
        Map<String, StateHandleImpl<?>> databaseHandles = new LinkedHashMap<String, StateHandleImpl<?>>();
        for (StateHandleImpl<?> handle : handles.values()) {
            DatabaseService database = handle.databaseService();
            if (database == null || !database.isAvailable()) {
                continue;
            }
            databaseHandles.putIfAbsent(handle.coordinatorKey(database), handle);
        }
        for (StateHandleImpl<?> handle : databaseHandles.values()) {
            DatabaseService database = handle.databaseService();
            if (database == null || !database.isAvailable()) {
                continue;
            }
            try {
                handle.ensureCoordinatorTables(database);
                try (Connection connection = handle.openConnection(database)) {
                    expired += PlayerStateTransferIntentStore.markExpired(connection, now);
                    aggregate.add(PlayerStateTransferIntentStore.countByState(connection));
                    aggregate.observeOldestOpen(PlayerStateTransferIntentStore.oldestOpenRequestedAt(connection));
                    String databaseLastError = PlayerStateTransferIntentStore.latestErrorSummary(connection);
                    if (!"none".equals(databaseLastError)) {
                        lastError = databaseLastError;
                    }
                    scannedDatabases++;
                }
            } catch (Exception exception) {
                lastError = safeMessage(exception);
                logger.warning("LmCore PlayerStateSync transfer reaper failed for "
                        + handle.pluginKey + "/" + handle.stateKey() + ": " + safeMessage(exception));
            }
        }
        aggregate.finish(scannedDatabases, expired, now, lastError);
        transferDiagnostics = aggregate;
        return expired;
    }

    private void subscribeRedis() {
        if (redis == null) {
            return;
        }
        try {
            redisSubscription = redis.subscribe(corePlugin, PLAYER_STATE_TOPIC, new cc.mcstory.lmcore.api.RedisEventHandler() {
                @Override
                public void handle(RedisEventEnvelope envelope) {
                    handleRedisEnvelope(envelope);
                }
            });
            handoffSubscription = redis.subscribe(corePlugin, PLAYER_STATE_HANDOFF_TOPIC, new cc.mcstory.lmcore.api.RedisEventHandler() {
                @Override
                public void handle(RedisEventEnvelope envelope) {
                    handleHandoffEnvelope(envelope);
                }
            });
        } catch (Exception exception) {
            logger.warning("LmCore PlayerStateSync redis subscribe failed: " + safeMessage(exception));
        }
    }

    private void handleRedisEnvelope(RedisEventEnvelope envelope) {
        if (envelope == null || envelope.payloadJson() == null || envelope.payloadJson().trim().isEmpty()) {
            return;
        }
        try {
            JsonObject payload = json.parseObject(envelope.payloadJson());
            String pluginKey = getRequiredString(payload, "pluginKey");
            String stateKey = getRequiredString(payload, "stateKey");
            String playerUuid = getRequiredString(payload, "playerUuid");
            String sessionId = getOptionalString(payload, "sessionId");
            long revision = payload.has("revision") ? payload.get("revision").getAsLong() : 0L;

            StateHandleImpl<?> handle = handles.get(handleKey(pluginKey, stateKey));
            if (handle == null) {
                return;
            }
            handle.markStale(UUID.fromString(playerUuid), sessionId, revision);
        } catch (Exception exception) {
            logger.warning("LmCore PlayerStateSync invalid redis payload: " + safeMessage(exception));
        }
    }

    private void handleHandoffEnvelope(RedisEventEnvelope envelope) {
        if (envelope == null || envelope.payloadJson() == null || envelope.payloadJson().trim().isEmpty()) {
            return;
        }
        if (envelope.targetServerId() != null
                && envelope.targetServerId().trim().length() > 0
                && !envelope.targetServerId().equalsIgnoreCase(serverIdentity.serverId())) {
            return;
        }
        try {
            JsonObject payload = json.parseObject(envelope.payloadJson());
            String pluginKey = getRequiredString(payload, "pluginKey");
            String stateKey = getRequiredString(payload, "stateKey");
            String playerUuid = getRequiredString(payload, "playerUuid");
            StateHandleImpl<?> handle = handles.get(handleKey(pluginKey, stateKey));
            if (handle == null) {
                return;
            }
            handle.handleHandoffRequest(UUID.fromString(playerUuid));
        } catch (Exception exception) {
            logger.warning("LmCore PlayerStateSync invalid handoff payload: " + safeMessage(exception));
        }
    }

    private String getRequiredString(JsonObject payload, String key) {
        String value = getOptionalString(payload, key);
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("missing " + key);
        }
        return value;
    }

    private String getOptionalString(JsonObject payload, String key) {
        return payload.has(key) && !payload.get(key).isJsonNull() ? payload.get(key).getAsString() : null;
    }

    private String handleKey(String pluginKey, String stateKey) {
        return pluginKey + ":" + stateKey;
    }

    private static String valueOrDash(Object value) {
        return value == null ? "-" : String.valueOf(value);
    }

    private String riskSummary() {
        List<String> risks = new ArrayList<String>();
        if (queryTimeoutSeconds <= 0) {
            risks.add("SQL_TIMEOUT_DISABLED");
        }
        int queueRemaining = executor.getQueue().remainingCapacity();
        if (queueRemaining <= Math.max(1, EXECUTOR_QUEUE_CAPACITY / 10)) {
            risks.add("WORKER_QUEUE_NEAR_FULL remaining=" + queueRemaining);
        }
        long oldestOpenRequestedAt = transferDiagnostics.oldestOpenRequestedAt;
        if (oldestOpenRequestedAt > 0L) {
            long oldestOpenAgeMillis = Math.max(0L, System.currentTimeMillis() - oldestOpenRequestedAt);
            risks.add("OPEN_TRANSFER_OLDEST_MS=" + oldestOpenAgeMillis);
        }
        return risks.isEmpty() ? "none" : joinRiskValues(risks);
    }

    private String joinRiskValues(List<String> values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (builder.length() > 0) {
                builder.append(", ");
            }
            builder.append(value);
        }
        return builder.toString();
    }

    private static SchemaReport inspectCoordinatorSchema(Connection connection) throws SQLException {
        SchemaReport report = new SchemaReport();
        inspectTable(connection, report, SESSION_TABLE, SESSION_COLUMNS, SESSION_PRIMARY_KEY);
        inspectTable(connection, report, REVISION_TABLE, REVISION_COLUMNS, REVISION_PRIMARY_KEY);
        inspectTable(connection, report, TRANSFER_TABLE, TRANSFER_COLUMNS, TRANSFER_PRIMARY_KEY);
        return report;
    }

    private static void inspectTable(Connection connection,
                                     SchemaReport report,
                                     String tableName,
                                     String[] requiredColumns,
                                     String[] requiredPrimaryKey) throws SQLException {
        Set<String> columns = tableColumns(connection, tableName);
        if (columns.isEmpty()) {
            report.addLine(tableName + ": missing");
            report.addProblem(tableName + " missing");
            return;
        }

        List<String> missingColumns = new ArrayList<String>();
        for (String requiredColumn : requiredColumns) {
            if (!columns.contains(requiredColumn.toUpperCase(Locale.ENGLISH))) {
                missingColumns.add(requiredColumn);
            }
        }

        List<String> primaryKey = primaryKeyColumns(connection, tableName);
        boolean primaryKeyOk = primaryKeyMatches(primaryKey, requiredPrimaryKey);
        StringBuilder line = new StringBuilder();
        line.append(tableName)
                .append(": columns=")
                .append(missingColumns.isEmpty() ? "ok" : "missing " + joinValues(missingColumns))
                .append(", primary-key=")
                .append(primaryKey.isEmpty() ? "missing" : joinValues(primaryKey));
        report.addLine(line.toString());

        if (!missingColumns.isEmpty()) {
            report.addProblem(tableName + " missing columns " + joinValues(missingColumns));
        }
        if (!primaryKeyOk) {
            report.addProblem(tableName + " primary-key expected " + joinValues(requiredPrimaryKey)
                    + " but was " + (primaryKey.isEmpty() ? "missing" : joinValues(primaryKey)));
        }
    }

    private static Set<String> tableColumns(Connection connection, String tableName) throws SQLException {
        Set<String> columns = new HashSet<String>();
        for (String catalog : catalogCandidates(connection)) {
            for (String candidate : tableNameCandidates(tableName)) {
                columns.clear();
                try (ResultSet resultSet = connection.getMetaData().getColumns(catalog, null, candidate, null)) {
                    while (resultSet.next()) {
                        String column = resultSet.getString("COLUMN_NAME");
                        if (column != null) {
                            columns.add(column.toUpperCase(Locale.ENGLISH));
                        }
                    }
                }
                if (!columns.isEmpty()) {
                    return new HashSet<String>(columns);
                }
            }
        }
        return new HashSet<String>();
    }

    private static List<String> primaryKeyColumns(Connection connection, String tableName) throws SQLException {
        for (String catalog : catalogCandidates(connection)) {
            for (String candidate : tableNameCandidates(tableName)) {
                TreeMap<Short, String> ordered = new TreeMap<Short, String>();
                try (ResultSet resultSet = connection.getMetaData().getPrimaryKeys(catalog, null, candidate)) {
                    while (resultSet.next()) {
                        String column = resultSet.getString("COLUMN_NAME");
                        if (column != null) {
                            ordered.put(resultSet.getShort("KEY_SEQ"), column.toUpperCase(Locale.ENGLISH));
                        }
                    }
                }
                if (!ordered.isEmpty()) {
                    return new ArrayList<String>(ordered.values());
                }
            }
        }
        return new ArrayList<String>();
    }

    private static List<String> catalogCandidates(Connection connection) throws SQLException {
        List<String> catalogs = new ArrayList<String>();
        String catalog = connection.getCatalog();
        if (catalog != null && !catalog.trim().isEmpty()) {
            catalogs.add(catalog);
        }
        catalogs.add(null);
        return catalogs;
    }

    private static List<String> tableNameCandidates(String tableName) {
        List<String> names = new ArrayList<String>();
        names.add(tableName);
        names.add(tableName.toUpperCase(Locale.ENGLISH));
        names.add(tableName.toLowerCase(Locale.ENGLISH));
        return names;
    }

    private static boolean primaryKeyMatches(List<String> actual, String[] expected) {
        if (actual.size() != expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (!actual.get(i).equals(expected[i].toUpperCase(Locale.ENGLISH))) {
                return false;
            }
        }
        return true;
    }

    private static String joinValues(List<String> values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (builder.length() > 0) {
                builder.append(',');
            }
            builder.append(value);
        }
        return builder.toString();
    }

    private static String joinValues(String[] values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (builder.length() > 0) {
                builder.append(',');
            }
            builder.append(value);
        }
        return builder.toString();
    }

    private String requireValue(String value, String label) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(label + " is blank");
        }
        return value.trim();
    }

    private String safeMessage(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        return message == null || message.trim().isEmpty()
                ? (throwable == null ? "unknown" : throwable.getClass().getSimpleName())
                : message;
    }

    private long positiveLong(long value, long fallback) {
        return value > 0L ? value : fallback;
    }

    private void configureWorkerThreads(int requestedThreads) {
        int threads = Math.max(1, Math.min(MAX_WORKER_THREADS, requestedThreads));
        if (threads > executor.getMaximumPoolSize()) {
            executor.setMaximumPoolSize(threads);
            executor.setCorePoolSize(threads);
            return;
        }
        executor.setCorePoolSize(threads);
        executor.setMaximumPoolSize(threads);
    }

    private static boolean isPrimaryThreadSafe() {
        try {
            return Bukkit.isPrimaryThread();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void startLeaseHeartbeat() {
        try {
            heartbeatTask = Bukkit.getScheduler().runTaskTimerAsynchronously(corePlugin, new Runnable() {
                @Override
                public void run() {
                    heartbeatAllSessions();
                }
            }, LEASE_HEARTBEAT_INTERVAL_TICKS, LEASE_HEARTBEAT_INTERVAL_TICKS);
        } catch (Throwable ignored) {
            heartbeatTask = null;
        }
    }

    private void configureTransferReaper() {
        stopTransferReaper();
        if (transferReaperIntervalSeconds <= 0) {
            return;
        }
        try {
            long periodTicks = Math.max(20L, transferReaperIntervalSeconds * 20L);
            transferReaperTask = Bukkit.getScheduler().runTaskTimerAsynchronously(corePlugin, new Runnable() {
                @Override
                public void run() {
                    reapExpiredTransfers();
                }
            }, periodTicks, periodTicks);
        } catch (Throwable ignored) {
            transferReaperTask = null;
        }
    }

    private void stopTransferReaper() {
        BukkitTask current = transferReaperTask;
        transferReaperTask = null;
        if (current != null) {
            current.cancel();
        }
    }

    private void stopLeaseHeartbeat() {
        BukkitTask current = heartbeatTask;
        heartbeatTask = null;
        if (current != null) {
            current.cancel();
        }
    }

    private final class StateHandleImpl<T> implements PlayerStateHandle<T> {
        private final String pluginKey;
        private final PlayerStateStore<T> store;
        private final PlayerStateSyncOptions options;
        private final ConcurrentMap<UUID, Entry<T>> entries = new ConcurrentHashMap<UUID, Entry<T>>();
        private final ConcurrentMap<UUID, CompletableFuture<?>> playerOperations = new ConcurrentHashMap<UUID, CompletableFuture<?>>();

        private StateHandleImpl(String pluginKey, PlayerStateStore<T> store, PlayerStateSyncOptions options) {
            this.pluginKey = pluginKey;
            this.store = store;
            this.options = options;
        }

        @Override
        public String pluginKey() {
            return pluginKey;
        }

        @Override
        public String stateKey() {
            return store.stateKey();
        }

        @Override
        public CompletableFuture<PlayerStateLoadState> ensureLoaded(UUID playerId) {
            if (playerId == null) {
                throw new IllegalArgumentException("playerId is null");
            }
            Entry<T> entry = entry(playerId);
            synchronized (entry) {
                if (entry.loadState == PlayerStateLoadState.READY) {
                    return CompletableFuture.completedFuture(PlayerStateLoadState.READY);
                }
                if (entry.loadState == PlayerStateLoadState.LOADING && entry.activeLoadFuture != null) {
                    return entry.activeLoadFuture;
                }
                entry.loadState = PlayerStateLoadState.LOADING;
                CompletableFuture<PlayerStateLoadState> future = enqueue(playerId, new TaskSupplier<PlayerStateLoadState>() {
                    @Override
                    public PlayerStateLoadState get() throws Exception {
                        return loadNow(playerId, entry);
                    }
                });
                entry.activeLoadFuture = future;
                future.whenComplete((state, throwable) -> {
                    synchronized (entry) {
                        if (entry.activeLoadFuture == future) {
                            entry.activeLoadFuture = null;
                        }
                        if (throwable != null) {
                            entry.loadState = PlayerStateLoadState.FAILED;
                            entry.lastError = safeMessage(throwable);
                        }
                    }
                });
                return future;
            }
        }

        @Override
        public PlayerStateLoadState loadState(UUID playerId) {
            Entry<T> entry = entries.get(playerId);
            return entry == null ? PlayerStateLoadState.NOT_REQUESTED : entry.loadState;
        }

        @Override
        public T snapshot(UUID playerId) {
            Entry<T> entry = entries.get(playerId);
            return entry == null ? null : entry.snapshot;
        }

        @Override
        public void setSnapshot(UUID playerId, T snapshot) {
            Entry<T> entry = entry(playerId);
            synchronized (entry) {
                entry.snapshot = snapshot;
                entry.dirty = true;
            }
        }

        @Override
        public CompletableFuture<PlayerStateSaveResult> save(UUID playerId) {
            if (playerId == null) {
                throw new IllegalArgumentException("playerId is null");
            }
            Entry<T> entry = entries.get(playerId);
            if (entry == null || (entry.loadState != PlayerStateLoadState.READY && entry.loadState != PlayerStateLoadState.STALE)) {
                return CompletableFuture.completedFuture(PlayerStateSaveResult.DATA_NOT_READY);
            }
            return enqueue(playerId, new TaskSupplier<PlayerStateSaveResult>() {
                @Override
                public PlayerStateSaveResult get() throws Exception {
                    return saveNow(playerId, entry);
                }
            });
        }

        @Override
        public boolean flush(UUID playerId, long timeoutMillis) {
            CompletableFuture<?> future = playerOperations.get(playerId);
            if (future == null) {
                return true;
            }
            return await(future, timeout(timeoutMillis), "flush");
        }

        @Override
        public boolean flushAll(long timeoutMillis) {
            long actualTimeout = timeout(timeoutMillis);
            boolean success = true;
            for (CompletableFuture<?> future : new ArrayList<CompletableFuture<?>>(playerOperations.values())) {
                if (!await(future, actualTimeout, "flushAll")) {
                    success = false;
                }
            }
            return success;
        }

        @Override
        public boolean release(UUID playerId, boolean flushFirst, long timeoutMillis) {
            if (playerId == null) {
                throw new IllegalArgumentException("playerId is null");
            }
            Entry<T> entry = entries.get(playerId);
            if (entry == null) {
                return true;
            }
            if (wouldBlockPrimaryThread(null, "release")) {
                return false;
            }
            final long actualTimeout = timeout(timeoutMillis);
            final ReleaseDeadline deadline = new ReleaseDeadline(deadlineFromNow(actualTimeout));
            CompletableFuture<Boolean> future = enqueue(playerId, new TaskSupplier<Boolean>() {
                @Override
                public Boolean get() throws Exception {
                    return flushFirst ? handoffNow(playerId, entry, deadline) : releaseNow(playerId, entry, deadline);
                }
            });
            boolean success = Boolean.TRUE.equals(awaitReleaseBoolean(future, deadline, actualTimeout, "release"));
            if (success) {
                entries.remove(playerId);
                playerOperations.remove(playerId);
            }
            return success;
        }

        private boolean prepareTransfer(UUID playerId,
                                        String transferId,
                                        String fencingToken,
                                        String targetServerId,
                                        long deadlineAt,
                                        long timeoutMillis) {
            Entry<T> entry = entries.get(playerId);
            if (entry == null) {
                return true;
            }
            if (wouldBlockPrimaryThread(null, "prepareTransfer")) {
                return false;
            }
            final long actualTimeout = timeout(timeoutMillis);
            final ReleaseDeadline deadline = new ReleaseDeadline(deadlineFromNow(actualTimeout));
            CompletableFuture<Boolean> future = enqueue(playerId, new TaskSupplier<Boolean>() {
                @Override
                public Boolean get() throws Exception {
                    return prepareTransferNow(playerId, entry, transferId, fencingToken, targetServerId, deadlineAt, deadline);
                }
            });
            return Boolean.TRUE.equals(awaitReleaseBoolean(future, deadline, actualTimeout, "prepareTransfer"));
        }

        private void completePreparedTransfer(UUID playerId) {
            entries.remove(playerId);
            playerOperations.remove(playerId);
        }

        private void cancelPreparedTransfer(UUID playerId, String transferId) {
            Entry<T> entry = entries.get(playerId);
            if (entry == null || entry.sessionId == null) {
                return;
            }
            DatabaseService database = databaseService();
            if (database == null || !database.isAvailable()) {
                return;
            }
            try {
                ensureCoordinatorTables(database);
                try (Connection connection = openConnection(database);
                     PreparedStatement statement = connection.prepareStatement(
                             "UPDATE lmcore_player_state_session SET load_state = ?, transfer_id = NULL, touched_at = ? " +
                                     "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND lease_epoch = ? AND transfer_id = ?")) {
                    statement.setString(1, "READY");
                    statement.setLong(2, System.currentTimeMillis());
                    statement.setString(3, pluginKey);
                    statement.setString(4, stateKey());
                    statement.setString(5, playerId.toString());
                    statement.setString(6, entry.sessionId);
                    statement.setLong(7, entry.leaseEpoch);
                    statement.setString(8, transferId);
                    statement.executeUpdate();
                }
            } catch (Exception exception) {
                logger.warning("LmCore PlayerStateSync failed to cancel prepared transfer for "
                        + pluginKey + "/" + stateKey() + "/" + playerId + ": " + safeMessage(exception));
            }
        }

        private void markTransferIntentFailed(String transferId, String errorCode) {
            DatabaseService database = databaseService();
            if (database == null || !database.isAvailable()) {
                return;
            }
            try {
                ensureCoordinatorTables(database);
                try (Connection connection = openConnection(database)) {
                    PlayerStateTransferIntentStore.markFailed(connection, pluginKey, stateKey(), transferId, errorCode);
                }
            } catch (Exception exception) {
                logger.warning("LmCore PlayerStateSync failed to mark transfer intent failed for "
                        + pluginKey + "/" + stateKey() + "/" + transferId + ": " + safeMessage(exception));
            }
        }

        private void markTransferIntentExpired(String transferId) {
            DatabaseService database = databaseService();
            if (database == null || !database.isAvailable()) {
                return;
            }
            try {
                ensureCoordinatorTables(database);
                try (Connection connection = openConnection(database)) {
                    PlayerStateTransferIntentStore.markExpired(connection, pluginKey, stateKey(), transferId);
                }
            } catch (Exception exception) {
                logger.warning("LmCore PlayerStateSync failed to mark transfer intent expired for "
                        + pluginKey + "/" + stateKey() + "/" + transferId + ": " + safeMessage(exception));
            }
        }

        private void validateRegistration() {
            DatabaseService database = databaseService();
            if (options.failFastWhenDatabaseUnavailable()) {
                if (database == null || !database.isAvailable() || !database.testConnection()) {
                    throw new IllegalStateException("LmCore database unavailable for " + pluginKey + "/" + stateKey());
                }
            }
            if (database != null && database.isAvailable()) {
                ensureCoordinatorTables(database);
            }
        }

        private PlayerStateLoadState loadNow(UUID playerId, Entry<T> entry) throws Exception {
            DatabaseService database = databaseService();
            if (database == null || !database.isAvailable()) {
                entry.loadState = PlayerStateLoadState.FAILED;
                entry.lastError = "database unavailable";
                if (options.failFastWhenDatabaseUnavailable()) {
                    throw new IllegalStateException("LmCore database unavailable for " + pluginKey + "/" + stateKey());
                }
                return entry.loadState;
            }
            ensureCoordinatorTables(database);

            String newSessionId = UUID.randomUUID().toString();
            long startedAt = System.currentTimeMillis();
            boolean handoffRequested = false;
            while (true) {
                long now = System.currentTimeMillis();
                SessionRow current = currentSessionRow(database, playerId);
                if (isTransferReady(current)) {
                    return loadFromPreparedTransfer(database, playerId, entry, current, newSessionId, now);
                }
                if (current != null
                        && !serverIdentity.serverId().equalsIgnoreCase(current.ownerServerId)
                        && !leaseExpired(current, now)) {
                    if (!handoffRequested) {
                        requestHandoff(playerId, current.ownerServerId);
                        handoffRequested = true;
                    }
                    if (now - startedAt >= options.handoffWaitMillis()) {
                        synchronized (entry) {
                            entry.lastError = "timed out waiting for remote session release from " + current.ownerServerId;
                            entry.loadState = PlayerStateLoadState.FAILED;
                        }
                        return entry.loadState;
                    }
                    sleepQuietly(HANDOFF_POLL_INTERVAL_MILLIS);
                    continue;
                }

                try (Connection connection = openConnection(database)) {
                    connection.setAutoCommit(false);
                    try {
                        SessionAcquireResult acquired = tryAcquireSession(connection, playerId, newSessionId, now);
                        if (!acquired.acquired) {
                            connection.rollback();
                            if (now - startedAt >= options.handoffWaitMillis()) {
                                synchronized (entry) {
                                    entry.lastError = "timed out acquiring player-state session";
                                    entry.loadState = PlayerStateLoadState.FAILED;
                                }
                                return entry.loadState;
                            }
                            sleepQuietly(HANDOFF_POLL_INTERVAL_MILLIS);
                            continue;
                        }
                        long revision = currentRevision(connection, playerId);
                        T snapshot = store.load(connection, playerId);
                        if (!touchSession(connection, playerId, newSessionId, acquired.leaseEpoch, "READY", now)) {
                            connection.rollback();
                            synchronized (entry) {
                                entry.loadState = PlayerStateLoadState.STALE;
                                entry.lastError = "session superseded during load";
                            }
                            return entry.loadState;
                        }
                        connection.commit();
                        synchronized (entry) {
                            entry.sessionId = newSessionId;
                            entry.leaseEpoch = acquired.leaseEpoch;
                            entry.revision = revision;
                            entry.snapshot = snapshot;
                            entry.dirty = false;
                            entry.lastError = null;
                            entry.loadState = PlayerStateLoadState.READY;
                        }
                        return entry.loadState;
                    } catch (Exception exception) {
                        rollbackQuietly(connection);
                        throw exception;
                    }
                }
            }
        }

        private PlayerStateLoadState loadFromPreparedTransfer(DatabaseService database,
                                                              UUID playerId,
                                                              Entry<T> entry,
                                                              SessionRow prepared,
                                                              String newSessionId,
                                                              long now) throws Exception {
            try (Connection connection = openConnection(database)) {
                connection.setAutoCommit(false);
                try {
                    PreparedTransferAcquireResult acquired = tryConsumePreparedTransfer(connection, playerId, prepared, newSessionId, now);
                    if (!acquired.acquired) {
                        connection.rollback();
                        if (PlayerStateTransferIntentStore.ERROR_DEADLINE_EXPIRED.equals(acquired.errorCode)) {
                            markTransferIntentExpired(prepared.transferId);
                        }
                        synchronized (entry) {
                            entry.lastError = acquired.errorCode;
                            entry.loadState = PlayerStateLoadState.FAILED;
                        }
                        return entry.loadState;
                    }

                    long revision = currentRevision(connection, playerId);
                    T snapshot = store.load(connection, playerId);
                    if (!touchSession(connection, playerId, newSessionId, acquired.leaseEpoch, "READY", now)) {
                        connection.rollback();
                        synchronized (entry) {
                            entry.loadState = PlayerStateLoadState.STALE;
                            entry.lastError = "session superseded during transfer consume";
                        }
                        return entry.loadState;
                    }
                    if (!PlayerStateTransferIntentStore.markCommitted(connection, pluginKey, stateKey(), prepared.transferId, now)) {
                        connection.rollback();
                        synchronized (entry) {
                            entry.lastError = "transfer intent was not ready during commit";
                            entry.loadState = PlayerStateLoadState.FAILED;
                        }
                        return entry.loadState;
                    }
                    connection.commit();
                    synchronized (entry) {
                        entry.sessionId = newSessionId;
                        entry.leaseEpoch = acquired.leaseEpoch;
                        entry.revision = revision;
                        entry.snapshot = snapshot;
                        entry.dirty = false;
                        entry.lastError = null;
                        entry.loadState = PlayerStateLoadState.READY;
                    }
                    return entry.loadState;
                } catch (Exception exception) {
                    rollbackQuietly(connection);
                    throw exception;
                }
            }
        }

        private void handleHandoffRequest(UUID playerId) {
            Entry<T> entry = entries.get(playerId);
            if (entry == null) {
                return;
            }
            final ReleaseDeadline deadline = new ReleaseDeadline(deadlineFromNow(options.defaultFlushTimeoutMillis()));
            CompletableFuture<Boolean> future = enqueue(playerId, new TaskSupplier<Boolean>() {
                @Override
                public Boolean get() throws Exception {
                    return handoffNow(playerId, entry, deadline);
                }
            });
            future.whenComplete((released, throwable) -> {
                if (throwable != null) {
                    logger.warning("LmCore PlayerStateSync handoff failed for " + pluginKey + "/" + stateKey()
                            + "/" + playerId + ": " + safeMessage(throwable));
                    return;
                }
                if (Boolean.TRUE.equals(released)) {
                    entries.remove(playerId, entry);
                }
            });
        }

        private boolean handoffNow(UUID playerId, Entry<T> entry, ReleaseDeadline deadline) throws Exception {
            if (!deadline.active()) {
                return false;
            }
            PlayerStateLoadState state = entry.loadState;
            if (state == PlayerStateLoadState.READY || state == PlayerStateLoadState.STALE) {
                PlayerStateSaveResult saveResult = saveNow(playerId, entry);
                if (saveResult != PlayerStateSaveResult.SUCCESS && saveResult != PlayerStateSaveResult.NO_CHANGES) {
                    return false;
                }
            }
            if (!deadline.active()) {
                return false;
            }
            return releaseNow(playerId, entry, deadline);
        }

        private boolean prepareTransferNow(UUID playerId,
                                           Entry<T> entry,
                                           String transferId,
                                           String fencingToken,
                                           String targetServerId,
                                           long deadlineAt,
                                           ReleaseDeadline deadline) throws Exception {
            if (!deadline.active()) {
                return false;
            }
            T snapshot;
            String sessionId;
            long leaseEpoch;
            long expectedRevision;
            boolean dirty;
            synchronized (entry) {
                if (entry.loadState != PlayerStateLoadState.READY) {
                    return false;
                }
                snapshot = entry.snapshot;
                sessionId = entry.sessionId;
                leaseEpoch = entry.leaseEpoch;
                expectedRevision = entry.revision;
                dirty = entry.dirty;
            }
            if (sessionId == null) {
                return false;
            }

            DatabaseService database = databaseService();
            if (database == null || !database.isAvailable()) {
                synchronized (entry) {
                    entry.lastError = "database unavailable during prepare transfer";
                    entry.loadState = PlayerStateLoadState.FAILED;
                }
                return false;
            }
            ensureCoordinatorTables(database);
            ensureTransferIntentRequested(database, playerId, transferId, fencingToken, targetServerId, deadlineAt);

            long now = System.currentTimeMillis();
            long nextRevision = expectedRevision;
            try (Connection connection = openConnection(database)) {
                connection.setAutoCommit(false);
                try {
                    if (!deadline.active()) {
                        connection.rollback();
                        markTransferIntentFailed(transferId, "DEADLINE_EXPIRED");
                        return false;
                    }
                    SessionRow currentSession = currentSessionRow(connection, playerId);
                    if (currentSession == null
                            || !sessionId.equals(currentSession.sessionId)
                            || currentSession.leaseEpoch != leaseEpoch) {
                        connection.rollback();
                        markTransferIntentFailed(transferId, "STALE_SESSION");
                        synchronized (entry) {
                            entry.loadState = PlayerStateLoadState.STALE;
                        }
                        return false;
                    }

                    if (dirty) {
                        long dbRevision = currentRevision(connection, playerId);
                        if (dbRevision != expectedRevision) {
                            connection.rollback();
                            markTransferIntentFailed(transferId, "STALE_REVISION");
                            synchronized (entry) {
                                entry.loadState = PlayerStateLoadState.STALE;
                            }
                            return false;
                        }
                        nextRevision = expectedRevision + 1L;
                        upsertRevision(connection, playerId, nextRevision, sessionId, now);
                        store.replace(connection, playerId, snapshot);
                    }

                    if (!deadline.active()) {
                        connection.rollback();
                        markTransferIntentFailed(transferId, "DEADLINE_EXPIRED");
                        return false;
                    }
                    if (!markSessionTransferReady(connection, playerId, sessionId, leaseEpoch, transferId, now)) {
                        connection.rollback();
                        markTransferIntentFailed(transferId, "STALE_SESSION");
                        synchronized (entry) {
                            entry.loadState = PlayerStateLoadState.STALE;
                        }
                        return false;
                    }
                    if (!PlayerStateTransferIntentStore.markReady(connection, pluginKey, stateKey(), transferId, now)) {
                        connection.rollback();
                        markTransferIntentFailed(transferId, "INTENT_NOT_REQUESTED");
                        return false;
                    }
                    connection.commit();
                    synchronized (entry) {
                        entry.revision = nextRevision;
                        entry.dirty = entry.snapshot != snapshot;
                        entry.lastError = null;
                    }
                    publishChange(playerId, entry.revision, sessionId, "transfer-ready");
                    return true;
                } catch (Exception exception) {
                    rollbackQuietly(connection);
                    markTransferIntentFailed(transferId, "ERROR");
                    synchronized (entry) {
                        entry.lastError = safeMessage(exception);
                        entry.loadState = PlayerStateLoadState.FAILED;
                    }
                    return false;
                }
            }
        }

        private PlayerStateSaveResult saveNow(UUID playerId, Entry<T> entry) throws Exception {
            T snapshot;
            String sessionId;
            long leaseEpoch;
            long expectedRevision;
            synchronized (entry) {
                if (!entry.dirty) {
                    return PlayerStateSaveResult.NO_CHANGES;
                }
                if (entry.loadState != PlayerStateLoadState.READY && entry.loadState != PlayerStateLoadState.STALE) {
                    return PlayerStateSaveResult.DATA_NOT_READY;
                }
                snapshot = entry.snapshot;
                sessionId = entry.sessionId;
                leaseEpoch = entry.leaseEpoch;
                expectedRevision = entry.revision;
            }

            DatabaseService database = databaseService();
            if (database == null || !database.isAvailable()) {
                synchronized (entry) {
                    entry.lastError = "database unavailable";
                    entry.loadState = PlayerStateLoadState.FAILED;
                }
                return PlayerStateSaveResult.FAILED;
            }
            ensureCoordinatorTables(database);

            long now = System.currentTimeMillis();
            try (Connection connection = openConnection(database)) {
                connection.setAutoCommit(false);
                try {
                    SessionRow currentSession = currentSessionRow(connection, playerId);
                    if (currentSession == null
                            || !sessionId.equals(currentSession.sessionId)
                            || currentSession.leaseEpoch != leaseEpoch) {
                        connection.rollback();
                        synchronized (entry) {
                            entry.loadState = PlayerStateLoadState.STALE;
                        }
                        return PlayerStateSaveResult.STALE_SESSION;
                    }

                    long dbRevision = currentRevision(connection, playerId);
                    if (dbRevision != expectedRevision) {
                        connection.rollback();
                        synchronized (entry) {
                            entry.loadState = PlayerStateLoadState.STALE;
                        }
                        return PlayerStateSaveResult.STALE_REVISION;
                    }

                    long nextRevision = expectedRevision + 1L;
                    upsertRevision(connection, playerId, nextRevision, sessionId, now);
                    store.replace(connection, playerId, snapshot);
                    if (!touchSession(connection, playerId, sessionId, leaseEpoch, "READY", now)) {
                        connection.rollback();
                        synchronized (entry) {
                            entry.loadState = PlayerStateLoadState.STALE;
                        }
                        return PlayerStateSaveResult.STALE_SESSION;
                    }
                    connection.commit();

                    synchronized (entry) {
                        entry.revision = nextRevision;
                        entry.dirty = entry.snapshot != snapshot;
                        entry.loadState = PlayerStateLoadState.READY;
                        entry.lastError = null;
                    }
                    publishChange(playerId, nextRevision, sessionId, "saved");
                    return PlayerStateSaveResult.SUCCESS;
                } catch (Exception exception) {
                    rollbackQuietly(connection);
                    throw exception;
                }
            } catch (Exception exception) {
                synchronized (entry) {
                    entry.lastError = safeMessage(exception);
                    entry.loadState = PlayerStateLoadState.FAILED;
                }
                return PlayerStateSaveResult.FAILED;
            }
        }

        private boolean releaseNow(UUID playerId, Entry<T> entry, ReleaseDeadline deadline) throws Exception {
            if (!deadline.active()) {
                return false;
            }
            String sessionId = entry.sessionId;
            long leaseEpoch = entry.leaseEpoch;
            DatabaseService database = databaseService();
            if (sessionId != null && (database == null || !database.isAvailable())) {
                synchronized (entry) {
                    entry.lastError = "database unavailable during release";
                }
                return false;
            }
            if (sessionId != null && database != null && database.isAvailable()) {
                if (!deadline.active()) {
                    return false;
                }
                ensureCoordinatorTables(database);
                if (!deadline.active()) {
                    return false;
                }
                try (Connection connection = openConnection(database)) {
                    connection.setAutoCommit(false);
                    try {
                        if (!deadline.active()) {
                            connection.rollback();
                            return false;
                        }
                        try (PreparedStatement statement = connection.prepareStatement(
                                "DELETE FROM lmcore_player_state_session " +
                                        "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND lease_epoch = ?")) {
                            statement.setString(1, pluginKey);
                            statement.setString(2, stateKey());
                            statement.setString(3, playerId.toString());
                            statement.setString(4, sessionId);
                            statement.setLong(5, leaseEpoch);
                            int deleted = statement.executeUpdate();
                            if (deleted == 0) {
                                connection.rollback();
                                synchronized (entry) {
                                    entry.loadState = PlayerStateLoadState.STALE;
                                }
                                return false;
                            }
                        }
                        if (!deadline.active()) {
                            connection.rollback();
                            return false;
                        }
                        connection.commit();
                    } catch (Exception exception) {
                        rollbackQuietly(connection);
                        throw exception;
                    }
                }
            }
            publishChange(playerId, entry.revision, sessionId, "released");
            return true;
        }

        private void publishChange(UUID playerId, long revision, String sessionId, String changeType) {
            if (!options.enableRedisInvalidation() || redis == null || !redis.enabled()) {
                return;
            }
            Map<String, Object> payload = new LinkedHashMap<String, Object>();
            payload.put("pluginKey", pluginKey);
            payload.put("stateKey", stateKey());
            payload.put("playerUuid", playerId.toString());
            payload.put("revision", revision);
            payload.put("sessionId", sessionId);
            payload.put("changeType", changeType);

            redis.publish(corePlugin, new RedisEventEnvelope(
                    UUID.randomUUID().toString(),
                    PLAYER_STATE_TOPIC,
                    serverIdentity.serverId(),
                    null,
                    playerId.toString(),
                    System.currentTimeMillis(),
                    json.toJson(payload)
            ));
        }

        private void markStale(UUID playerId, String eventSessionId, long eventRevision) {
            Entry<T> entry = entries.get(playerId);
            if (entry == null) {
                return;
            }
            synchronized (entry) {
                if (entry.sessionId != null && entry.sessionId.equals(eventSessionId)) {
                    return;
                }
                if (eventRevision <= entry.revision && entry.loadState != PlayerStateLoadState.LOADING) {
                    return;
                }
                entry.loadState = PlayerStateLoadState.STALE;
            }
        }

        private int count(PlayerStateLoadState state) {
            int count = 0;
            for (Entry<T> entry : entries.values()) {
                if (entry.loadState == state) {
                    count++;
                }
            }
            return count;
        }

        private int dirtyCount() {
            int count = 0;
            for (Entry<T> entry : entries.values()) {
                if (entry.dirty) {
                    count++;
                }
            }
            return count;
        }

        private String playerStatusLine(UUID playerId) throws Exception {
            Entry<T> entry = entries.get(playerId);
            StringBuilder builder = new StringBuilder();
            builder.append(pluginKey).append('/').append(stateKey());
            if (entry == null) {
                builder.append(" local=").append(PlayerStateLoadState.NOT_REQUESTED)
                        .append(", dirty=false, session=-, epoch=-, revision=-, last-error=-");
            } else {
                builder.append(" local=").append(entry.loadState)
                        .append(", dirty=").append(entry.dirty)
                        .append(", session=").append(valueOrDash(entry.sessionId))
                        .append(", epoch=").append(entry.leaseEpoch)
                        .append(", revision=").append(entry.revision)
                        .append(", last-error=").append(valueOrDash(entry.lastError));
            }

            DatabaseService database = databaseService();
            if (database == null || !database.isAvailable()) {
                builder.append(" | db=unavailable");
                return builder.toString();
            }
            ensureCoordinatorTables(database);
            SessionRow row = currentSessionRow(database, playerId);
            if (row == null) {
                builder.append(" | db-session=missing");
                return builder.toString();
            }
            builder.append(" | db-owner=").append(row.ownerServerId)
                    .append(", db-state=").append(row.loadState)
                    .append(", db-epoch=").append(row.leaseEpoch)
                    .append(", db-touched-at=").append(row.touchedAt)
                    .append(", db-transfer=").append(valueOrDash(row.transferId));
            return builder.toString();
        }

        private void heartbeatActiveSessions() {
            for (Map.Entry<UUID, Entry<T>> mapEntry : entries.entrySet()) {
                UUID playerId = mapEntry.getKey();
                Entry<T> entry = mapEntry.getValue();
                if (entry == null || entry.sessionId == null) {
                    continue;
                }
                if (entry.loadState != PlayerStateLoadState.READY
                        && entry.loadState != PlayerStateLoadState.STALE
                        && entry.loadState != PlayerStateLoadState.LOADING) {
                    continue;
                }
                if (entry.heartbeatPending) {
                    continue;
                }
                synchronized (entry) {
                    if (entry.heartbeatPending || entry.sessionId == null) {
                        continue;
                    }
                    entry.heartbeatPending = true;
                }
                CompletableFuture<Boolean> future = enqueue(playerId, new TaskSupplier<Boolean>() {
                    @Override
                    public Boolean get() throws Exception {
                        return heartbeatNow(playerId, entry);
                    }
                });
                future.whenComplete((refreshed, throwable) -> {
                    synchronized (entry) {
                        entry.heartbeatPending = false;
                    }
                });
            }
        }

        private void clearLocalState() {
            entries.clear();
            playerOperations.clear();
        }

        private Entry<T> entry(UUID playerId) {
            Entry<T> existing = entries.get(playerId);
            if (existing != null) {
                return existing;
            }
            Entry<T> created = new Entry<T>();
            Entry<T> previous = entries.putIfAbsent(playerId, created);
            return previous == null ? created : previous;
        }

        private DatabaseService databaseService() {
            return databases.database(pluginKey);
        }

        private Connection openConnection(DatabaseService database) throws SQLException {
            Connection connection = database.getConnection();
            if (queryTimeoutSeconds <= 0) {
                return connection;
            }
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    Object result;
                    try {
                        result = method.invoke(connection, args);
                    } catch (InvocationTargetException exception) {
                        throw exception.getTargetException();
                    }
                    if (result instanceof Statement && createsStatement(method.getName())) {
                        applyQueryTimeout((Statement) result);
                    }
                    return result;
                }
            };
            return (Connection) Proxy.newProxyInstance(
                    DefaultPlayerStateSyncService.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    handler
            );
        }

        private boolean createsStatement(String methodName) {
            return "createStatement".equals(methodName)
                    || "prepareStatement".equals(methodName)
                    || "prepareCall".equals(methodName);
        }

        private void applyQueryTimeout(Statement statement) {
            try {
                statement.setQueryTimeout(queryTimeoutSeconds);
            } catch (SQLFeatureNotSupportedException ignored) {
                // Legacy MySQL drivers may not support per-statement timeouts.
            } catch (SQLException ignored) {
                // Query timeout is a best-effort guard; the SQL operation still runs without it.
            }
        }

        private long timeout(long requested) {
            return requested > 0L ? requested : options.defaultFlushTimeoutMillis();
        }

        private long deadlineFromNow(long timeoutMillis) {
            long timeoutNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(1L, timeoutMillis));
            return System.nanoTime() + timeoutNanos;
        }

        private boolean deadlineExpired(long deadlineNanos) {
            return System.nanoTime() - deadlineNanos >= 0L;
        }

        private boolean await(CompletableFuture<?> future, long timeoutMillis) {
            return await(future, timeoutMillis, "await");
        }

        private boolean await(CompletableFuture<?> future, long timeoutMillis, String operation) {
            if (wouldBlockPrimaryThread(future, operation)) {
                return false;
            }
            try {
                future.get(timeoutMillis, TimeUnit.MILLISECONDS);
                return true;
            } catch (Exception exception) {
                return false;
            }
        }

        private Boolean awaitReleaseBoolean(CompletableFuture<Boolean> future,
                                            ReleaseDeadline deadline,
                                            long timeoutMillis,
                                            String operation) {
            if (wouldBlockPrimaryThread(future, operation)) {
                deadline.cancel();
                return Boolean.FALSE;
            }
            try {
                return future.get(timeoutMillis, TimeUnit.MILLISECONDS);
            } catch (TimeoutException exception) {
                deadline.cancel();
                return Boolean.FALSE;
            } catch (InterruptedException exception) {
                deadline.cancel();
                Thread.currentThread().interrupt();
                return Boolean.FALSE;
            } catch (Exception exception) {
                return Boolean.FALSE;
            }
        }

        private boolean wouldBlockPrimaryThread(CompletableFuture<?> future, String operation) {
            if (!primaryThreadChecker.getAsBoolean()) {
                return false;
            }
            if (future != null && future.isDone()) {
                return false;
            }
            logger.warning("LmCore PlayerStateSync " + operation + " refused to block on Bukkit primary thread for "
                    + pluginKey + "/" + stateKey());
            return true;
        }

        private <R> CompletableFuture<R> enqueue(UUID playerId, TaskSupplier<R> supplier) {
            while (true) {
                CompletableFuture<?> previous = playerOperations.get(playerId);
                CompletableFuture<R> next;
                if (previous == null) {
                    next = schedule(supplier);
                    if (playerOperations.putIfAbsent(playerId, next) == null) {
                        cleanupOperation(playerId, next);
                        return next;
                    }
                    continue;
                }
                next = previous.handle((ignored, throwable) -> null)
                        .thenCompose(ignored -> schedule(supplier));
                if (playerOperations.replace(playerId, previous, next)) {
                    cleanupOperation(playerId, next);
                    return next;
                }
            }
        }

        private <R> void cleanupOperation(UUID playerId, CompletableFuture<R> future) {
            future.whenComplete((result, throwable) -> {
                CompletableFuture<?> current = playerOperations.get(playerId);
                if (current == future) {
                    playerOperations.remove(playerId, future);
                }
            });
        }

        private <R> CompletableFuture<R> schedule(TaskSupplier<R> supplier) {
            CompletableFuture<R> future = new CompletableFuture<R>();
            try {
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            future.complete(invokeSupplier(supplier));
                        } catch (Throwable throwable) {
                            future.completeExceptionally(throwable);
                        }
                    }
                });
            } catch (RuntimeException exception) {
                future.completeExceptionally(exception);
            }
            return future;
        }

        private <R> R invokeSupplier(TaskSupplier<R> supplier) {
            try {
                return supplier.get();
            } catch (RuntimeException exception) {
                throw exception;
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }

        private void ensureCoordinatorTables(DatabaseService database) {
            String coordinatorKey = coordinatorKey(database);
            if (DefaultPlayerStateSyncService.this.coordinatorTablesReady.containsKey(coordinatorKey)) {
                return;
            }
            synchronized (coordinatorTablesLock) {
                if (DefaultPlayerStateSyncService.this.coordinatorTablesReady.containsKey(coordinatorKey)) {
                    return;
                }
                try (Connection connection = openConnection(database)) {
                    if (schemaAutoMigrate) {
                        try (Statement statement = connection.createStatement()) {
                            statement.execute("CREATE TABLE IF NOT EXISTS lmcore_player_state_session (" +
                                    "plugin_key VARCHAR(64) NOT NULL," +
                                    "state_key VARCHAR(64) NOT NULL," +
                                    "player_uuid VARCHAR(36) NOT NULL," +
                                    "session_id VARCHAR(36) NOT NULL," +
                                    "owner_server_id VARCHAR(64) NOT NULL," +
                                    "load_state VARCHAR(16) NOT NULL," +
                                    "acquired_at BIGINT NOT NULL," +
                                    "touched_at BIGINT NOT NULL," +
                                    "lease_epoch BIGINT NOT NULL DEFAULT 0," +
                                    "transfer_id VARCHAR(36)," +
                                    "PRIMARY KEY (plugin_key, state_key, player_uuid)) ENGINE=InnoDB");
                            ensureSessionLeaseEpochColumn(statement);
                            ensureSessionTransferIdColumn(statement);
                            statement.execute("CREATE TABLE IF NOT EXISTS lmcore_player_state_revision (" +
                                    "plugin_key VARCHAR(64) NOT NULL," +
                                    "state_key VARCHAR(64) NOT NULL," +
                                    "player_uuid VARCHAR(36) NOT NULL," +
                                    "revision BIGINT NOT NULL," +
                                    "updated_at BIGINT NOT NULL," +
                                    "updated_by_server VARCHAR(64) NOT NULL," +
                                    "updated_by_session VARCHAR(36) NOT NULL," +
                                    "PRIMARY KEY (plugin_key, state_key, player_uuid)) ENGINE=InnoDB");
                            PlayerStateTransferIntentStore.ensureTable(statement);
                        }
                    } else {
                        SchemaReport report = inspectCoordinatorSchema(connection);
                        if (!report.valid()) {
                            throw new IllegalStateException("player-state schema invalid and player-state.schema-auto-migrate=false: "
                                    + report.problemSummary());
                        }
                    }
                    DefaultPlayerStateSyncService.this.coordinatorTablesReady.put(coordinatorKey, Boolean.TRUE);
                } catch (Exception exception) {
                    throw new IllegalStateException("Failed to initialize player-state coordination tables for " + pluginKey + "/" + stateKey(), exception);
                }
            }
        }

        private boolean heartbeatNow(UUID playerId, Entry<T> entry) throws Exception {
            String sessionId = entry.sessionId;
            long leaseEpoch = entry.leaseEpoch;
            if (sessionId == null) {
                return false;
            }
            DatabaseService database = databaseService();
            if (database == null || !database.isAvailable()) {
                return false;
            }
            ensureCoordinatorTables(database);
            long now = System.currentTimeMillis();
            try (Connection connection = openConnection(database);
                 PreparedStatement statement = connection.prepareStatement(
                         "UPDATE lmcore_player_state_session SET touched_at = ? " +
                                 "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND lease_epoch = ?")) {
                statement.setLong(1, now);
                statement.setString(2, pluginKey);
                statement.setString(3, stateKey());
                statement.setString(4, playerId.toString());
                statement.setString(5, sessionId);
                statement.setLong(6, leaseEpoch);
                boolean refreshed = statement.executeUpdate() > 0;
                if (!refreshed) {
                    synchronized (entry) {
                        entry.loadState = PlayerStateLoadState.STALE;
                    }
                }
                return refreshed;
            }
        }

        private SessionRow currentSessionRow(DatabaseService database, UUID playerId) throws SQLException {
            try (Connection connection = openConnection(database)) {
                return currentSessionRow(connection, playerId);
            }
        }

        private SessionRow currentSessionRow(Connection connection, UUID playerId) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT session_id, owner_server_id, load_state, touched_at, lease_epoch, transfer_id " +
                            "FROM lmcore_player_state_session WHERE plugin_key = ? AND state_key = ? AND player_uuid = ?")) {
                statement.setString(1, pluginKey);
                statement.setString(2, stateKey());
                statement.setString(3, playerId.toString());
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next()) {
                        return null;
                    }
                    return new SessionRow(
                            resultSet.getString("session_id"),
                            resultSet.getString("owner_server_id"),
                            resultSet.getString("load_state"),
                            resultSet.getLong("touched_at"),
                            resultSet.getLong("lease_epoch"),
                            resultSet.getString("transfer_id")
                    );
                }
            }
        }

        private void ensureTransferIntentRequested(DatabaseService database,
                                                   UUID playerId,
                                                   String transferId,
                                                   String fencingToken,
                                                   String targetServerId,
                                                   long deadlineAt) throws SQLException {
            long now = System.currentTimeMillis();
            try (Connection connection = openConnection(database)) {
                connection.setAutoCommit(false);
                try {
                    PlayerStateTransferIntentStore.createIfAbsent(connection, new PlayerStateTransferIntent(
                            pluginKey,
                            stateKey(),
                            transferId,
                            playerId,
                            serverIdentity.serverId(),
                            targetServerId,
                            PlayerStateTransferIntentStore.STATE_REQUESTED,
                            fencingToken,
                            now,
                            deadlineAt,
                            null,
                            null,
                            null
                    ));
                    connection.commit();
                } catch (SQLException exception) {
                    rollbackQuietly(connection);
                    throw exception;
                }
            }
        }

        private boolean markSessionTransferReady(Connection connection,
                                                 UUID playerId,
                                                 String sessionId,
                                                 long leaseEpoch,
                                                 String transferId,
                                                 long touchedAt) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE lmcore_player_state_session SET load_state = ?, touched_at = ?, transfer_id = ? " +
                            "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND lease_epoch = ?")) {
                statement.setString(1, "TRANSFER_READY");
                statement.setLong(2, touchedAt);
                statement.setString(3, transferId);
                statement.setString(4, pluginKey);
                statement.setString(5, stateKey());
                statement.setString(6, playerId.toString());
                statement.setString(7, sessionId);
                statement.setLong(8, leaseEpoch);
                return statement.executeUpdate() > 0;
            }
        }

        private boolean isTransferReady(SessionRow current) {
            return current != null
                    && "TRANSFER_READY".equalsIgnoreCase(current.loadState)
                    && current.transferId != null;
        }

        private PreparedTransferAcquireResult tryConsumePreparedTransfer(Connection connection,
                                                                         UUID playerId,
                                                                         SessionRow prepared,
                                                                         String newSessionId,
                                                                         long acquiredAt) throws SQLException {
            if (prepared.transferId == null) {
                return new PreparedTransferAcquireResult(false, 0L, "TRANSFER_ID_MISSING");
            }
            PlayerStateTransferIntent intent = PlayerStateTransferIntentStore.find(connection, pluginKey, stateKey(), prepared.transferId);
            if (intent == null) {
                return new PreparedTransferAcquireResult(false, 0L, "TRANSFER_INTENT_MISSING");
            }
            if (!playerId.equals(intent.playerId())) {
                return new PreparedTransferAcquireResult(false, 0L, "TRANSFER_PLAYER_MISMATCH");
            }
            if (!prepared.ownerServerId.equalsIgnoreCase(intent.sourceServerId())) {
                return new PreparedTransferAcquireResult(false, 0L, "TRANSFER_SOURCE_MISMATCH");
            }
            if (!PlayerStateTransferIntentStore.STATE_READY.equals(intent.state())) {
                return new PreparedTransferAcquireResult(false, 0L, "TRANSFER_NOT_READY");
            }
            if (intent.deadlineAt() <= acquiredAt) {
                return new PreparedTransferAcquireResult(false, 0L, PlayerStateTransferIntentStore.ERROR_DEADLINE_EXPIRED);
            }
            if (!serverIdentity.serverId().equalsIgnoreCase(intent.targetServerId())) {
                return new PreparedTransferAcquireResult(false, 0L, "TRANSFER_TARGET_MISMATCH");
            }

            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE lmcore_player_state_session " +
                            "SET session_id = ?, owner_server_id = ?, load_state = ?, acquired_at = ?, touched_at = ?, transfer_id = NULL, lease_epoch = lease_epoch + 1 " +
                            "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND owner_server_id = ? " +
                            "AND load_state = ? AND transfer_id = ? AND lease_epoch = ?")) {
                statement.setString(1, newSessionId);
                statement.setString(2, serverIdentity.serverId());
                statement.setString(3, "LOADING");
                statement.setLong(4, acquiredAt);
                statement.setLong(5, acquiredAt);
                statement.setString(6, pluginKey);
                statement.setString(7, stateKey());
                statement.setString(8, playerId.toString());
                statement.setString(9, prepared.sessionId);
                statement.setString(10, prepared.ownerServerId);
                statement.setString(11, "TRANSFER_READY");
                statement.setString(12, prepared.transferId);
                statement.setLong(13, prepared.leaseEpoch);
                if (statement.executeUpdate() <= 0) {
                    return new PreparedTransferAcquireResult(false, 0L, "TRANSFER_SESSION_STALE");
                }
            }

            SessionRow acquired = currentSessionRow(connection, playerId);
            if (acquired != null && newSessionId.equals(acquired.sessionId)) {
                return new PreparedTransferAcquireResult(true, acquired.leaseEpoch, null);
            }
            return new PreparedTransferAcquireResult(false, 0L, "TRANSFER_SESSION_STALE");
        }

        private SessionAcquireResult tryAcquireSession(Connection connection, UUID playerId, String sessionId, long acquiredAt) throws SQLException {
            long staleBefore = acquiredAt - Math.max(1000L, options.sessionLeaseMillis());
            try (PreparedStatement update = connection.prepareStatement(
                    "UPDATE lmcore_player_state_session SET session_id = ?, owner_server_id = ?, load_state = ?, acquired_at = ?, touched_at = ?, transfer_id = NULL, lease_epoch = lease_epoch + 1 " +
                            "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND (owner_server_id = ? OR touched_at <= ?)")) {
                update.setString(1, sessionId);
                update.setString(2, serverIdentity.serverId());
                update.setString(3, "LOADING");
                update.setLong(4, acquiredAt);
                update.setLong(5, acquiredAt);
                update.setString(6, pluginKey);
                update.setString(7, stateKey());
                update.setString(8, playerId.toString());
                update.setString(9, serverIdentity.serverId());
                update.setLong(10, staleBefore);
                if (update.executeUpdate() > 0) {
                    SessionRow acquired = currentSessionRow(connection, playerId);
                    if (acquired != null && sessionId.equals(acquired.sessionId)) {
                        return new SessionAcquireResult(true, acquired.leaseEpoch);
                    }
                    return new SessionAcquireResult(false, 0L);
                }
            }

            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO lmcore_player_state_session " +
                            "(plugin_key, state_key, player_uuid, session_id, owner_server_id, load_state, acquired_at, touched_at, lease_epoch) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                insert.setString(1, pluginKey);
                insert.setString(2, stateKey());
                insert.setString(3, playerId.toString());
                insert.setString(4, sessionId);
                insert.setString(5, serverIdentity.serverId());
                insert.setString(6, "LOADING");
                insert.setLong(7, acquiredAt);
                insert.setLong(8, acquiredAt);
                insert.setLong(9, 1L);
                try {
                    return insert.executeUpdate() > 0
                            ? new SessionAcquireResult(true, 1L)
                            : new SessionAcquireResult(false, 0L);
                } catch (SQLException duplicate) {
                    if (isDuplicateKey(duplicate)) {
                        return new SessionAcquireResult(false, 0L);
                    }
                    throw duplicate;
                }
            }
        }

        private boolean touchSession(Connection connection, UUID playerId, String sessionId, long leaseEpoch, String loadState, long touchedAt) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE lmcore_player_state_session SET load_state = ?, touched_at = ?, transfer_id = NULL " +
                            "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND lease_epoch = ?")) {
                statement.setString(1, loadState);
                statement.setLong(2, touchedAt);
                statement.setString(3, pluginKey);
                statement.setString(4, stateKey());
                statement.setString(5, playerId.toString());
                statement.setString(6, sessionId);
                statement.setLong(7, leaseEpoch);
                return statement.executeUpdate() > 0;
            }
        }

        private boolean leaseExpired(SessionRow current, long now) {
            if (current == null) {
                return true;
            }
            return current.touchedAt + Math.max(1000L, options.sessionLeaseMillis()) <= now;
        }

        private long currentRevision(Connection connection, UUID playerId) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT revision FROM lmcore_player_state_revision WHERE plugin_key = ? AND state_key = ? AND player_uuid = ?")) {
                statement.setString(1, pluginKey);
                statement.setString(2, stateKey());
                statement.setString(3, playerId.toString());
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next() ? resultSet.getLong(1) : 0L;
                }
            }
        }

        private void upsertRevision(Connection connection, UUID playerId, long revision, String sessionId, long updatedAt) throws SQLException {
            try (PreparedStatement update = connection.prepareStatement(
                    "UPDATE lmcore_player_state_revision SET revision = ?, updated_at = ?, updated_by_server = ?, updated_by_session = ? " +
                            "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ?")) {
                update.setLong(1, revision);
                update.setLong(2, updatedAt);
                update.setString(3, serverIdentity.serverId());
                update.setString(4, sessionId);
                update.setString(5, pluginKey);
                update.setString(6, stateKey());
                update.setString(7, playerId.toString());
                if (update.executeUpdate() > 0) {
                    return;
                }
            }

            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO lmcore_player_state_revision " +
                            "(plugin_key, state_key, player_uuid, revision, updated_at, updated_by_server, updated_by_session) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                insert.setString(1, pluginKey);
                insert.setString(2, stateKey());
                insert.setString(3, playerId.toString());
                insert.setLong(4, revision);
                insert.setLong(5, updatedAt);
                insert.setString(6, serverIdentity.serverId());
                insert.setString(7, sessionId);
                try {
                    insert.executeUpdate();
                } catch (SQLException duplicate) {
                    if (!isDuplicateKey(duplicate)) {
                        throw duplicate;
                    }
                    try (PreparedStatement retry = connection.prepareStatement(
                            "UPDATE lmcore_player_state_revision SET revision = ?, updated_at = ?, updated_by_server = ?, updated_by_session = ? " +
                                    "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ?")) {
                        retry.setLong(1, revision);
                        retry.setLong(2, updatedAt);
                        retry.setString(3, serverIdentity.serverId());
                        retry.setString(4, sessionId);
                        retry.setString(5, pluginKey);
                        retry.setString(6, stateKey());
                        retry.setString(7, playerId.toString());
                        if (retry.executeUpdate() > 0) {
                            return;
                        }
                    }
                    throw new SQLException("Failed to upsert player-state revision after duplicate-key retry for "
                            + pluginKey + "/" + stateKey() + "/" + playerId);
                }
            }
        }

        private void requestHandoff(UUID playerId, String ownerServerId) {
            if (redis == null || !redis.enabled() || ownerServerId == null || ownerServerId.trim().isEmpty()) {
                return;
            }
            Map<String, Object> payload = new LinkedHashMap<String, Object>();
            payload.put("pluginKey", pluginKey);
            payload.put("stateKey", stateKey());
            payload.put("playerUuid", playerId.toString());
            payload.put("requestedByServerId", serverIdentity.serverId());
            payload.put("requestedAt", System.currentTimeMillis());
            redis.publish(corePlugin, new RedisEventEnvelope(
                    UUID.randomUUID().toString(),
                    PLAYER_STATE_HANDOFF_TOPIC,
                    serverIdentity.serverId(),
                    ownerServerId,
                    playerId.toString(),
                    System.currentTimeMillis(),
                    json.toJson(payload)
            ));
        }

        private void sleepQuietly(long millis) {
            try {
                TimeUnit.MILLISECONDS.sleep(Math.max(1L, millis));
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }

        private String coordinatorKey(DatabaseService database) {
            String jdbcUrl = database == null ? "" : database.jdbcUrl();
            String driver = database == null ? "" : database.driverClassName();
            return jdbcUrl + "|" + driver;
        }

        private void ensureSessionLeaseEpochColumn(Statement statement) throws SQLException {
            try {
                statement.execute("ALTER TABLE lmcore_player_state_session " +
                        "ADD COLUMN lease_epoch BIGINT NOT NULL DEFAULT 0");
            } catch (SQLException exception) {
                if (!isDuplicateColumn(exception)) {
                    throw exception;
                }
            }
        }

        private void ensureSessionTransferIdColumn(Statement statement) throws SQLException {
            try {
                statement.execute("ALTER TABLE lmcore_player_state_session " +
                        "ADD COLUMN transfer_id VARCHAR(36)");
            } catch (SQLException exception) {
                if (!isDuplicateColumn(exception)) {
                    throw exception;
                }
            }
        }

        private boolean isDuplicateKey(SQLException exception) {
            SQLException current = exception;
            while (current != null) {
                String sqlState = current.getSQLState();
                String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase();
                if ("23505".equals(sqlState)
                        || current.getErrorCode() == 1062
                        || (current instanceof SQLIntegrityConstraintViolationException && message.contains("duplicate"))) {
                    return true;
                }
                current = current.getNextException();
            }
            return false;
        }

        private boolean isDuplicateColumn(SQLException exception) {
            SQLException current = exception;
            while (current != null) {
                String sqlState = current.getSQLState();
                String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase();
                if ("42S21".equals(sqlState)
                        || current.getErrorCode() == 1060
                        || current.getErrorCode() == 42121
                        || message.contains("duplicate column")
                        || message.contains("column already exists")) {
                    return true;
                }
                current = current.getNextException();
            }
            return false;
        }

        private final class ReleaseDeadline {
            private final long deadlineNanos;
            private final AtomicBoolean cancelled = new AtomicBoolean(false);

            private ReleaseDeadline(long deadlineNanos) {
                this.deadlineNanos = deadlineNanos;
            }

            private boolean active() {
                return !cancelled.get() && !deadlineExpired(deadlineNanos);
            }

            private void cancel() {
                cancelled.set(true);
            }
        }

        private void rollbackQuietly(Connection connection) {
            if (connection == null) {
                return;
            }
            try {
                connection.rollback();
            } catch (SQLException ignored) {
            }
        }

        private final class SessionRow {
            private final String sessionId;
            private final String ownerServerId;
            private final String loadState;
            private final long touchedAt;
            private final long leaseEpoch;
            private final String transferId;

            private SessionRow(String sessionId, String ownerServerId, String loadState, long touchedAt, long leaseEpoch, String transferId) {
                this.sessionId = sessionId;
                this.ownerServerId = ownerServerId;
                this.loadState = loadState;
                this.touchedAt = touchedAt;
                this.leaseEpoch = leaseEpoch;
                this.transferId = transferId;
            }
        }

        private final class SessionAcquireResult {
            private final boolean acquired;
            private final long leaseEpoch;

            private SessionAcquireResult(boolean acquired, long leaseEpoch) {
                this.acquired = acquired;
                this.leaseEpoch = leaseEpoch;
            }
        }

        private final class PreparedTransferAcquireResult {
            private final boolean acquired;
            private final long leaseEpoch;
            private final String errorCode;

            private PreparedTransferAcquireResult(boolean acquired, long leaseEpoch, String errorCode) {
                this.acquired = acquired;
                this.leaseEpoch = leaseEpoch;
                this.errorCode = errorCode;
            }
        }
    }

    private interface TaskSupplier<R> {
        R get() throws Exception;
    }

    private static final class SchemaReport {
        private final List<String> lines = new ArrayList<String>();
        private final List<String> problems = new ArrayList<String>();

        private void addLine(String line) {
            lines.add(line);
        }

        private void addProblem(String problem) {
            problems.add(problem);
        }

        private boolean valid() {
            return problems.isEmpty();
        }

        private String problemSummary() {
            return joinValues(problems);
        }
    }

    private static final class TransferDiagnostics {
        private int requested;
        private int ready;
        private int committed;
        private int failed;
        private int expired;
        private int scannedDatabases;
        private int lastExpired;
        private long lastScanAt;
        private long oldestOpenRequestedAt;
        private String lastError = "none";

        private static TransferDiagnostics empty() {
            TransferDiagnostics diagnostics = new TransferDiagnostics();
            diagnostics.lastError = "none";
            return diagnostics;
        }

        private static TransferDiagnostics emptyMutable() {
            return empty();
        }

        private void add(Map<String, Integer> counts) {
            requested += count(counts, PlayerStateTransferIntentStore.STATE_REQUESTED);
            ready += count(counts, PlayerStateTransferIntentStore.STATE_READY);
            committed += count(counts, PlayerStateTransferIntentStore.STATE_COMMITTED);
            failed += count(counts, PlayerStateTransferIntentStore.STATE_FAILED);
            expired += count(counts, PlayerStateTransferIntentStore.STATE_EXPIRED);
        }

        private void observeOldestOpen(Long requestedAt) {
            if (requestedAt == null || requestedAt.longValue() <= 0L) {
                return;
            }
            if (oldestOpenRequestedAt <= 0L || requestedAt.longValue() < oldestOpenRequestedAt) {
                oldestOpenRequestedAt = requestedAt.longValue();
            }
        }

        private void finish(int scannedDatabases, int lastExpired, long lastScanAt, String lastError) {
            this.scannedDatabases = scannedDatabases;
            this.lastExpired = lastExpired;
            this.lastScanAt = lastScanAt;
            this.lastError = lastError == null || lastError.trim().isEmpty() ? "none" : lastError;
        }

        private String describe() {
            return "REQUESTED=" + requested
                    + ", READY=" + ready
                    + ", COMMITTED=" + committed
                    + ", FAILED=" + failed
                    + ", EXPIRED=" + expired
                    + ", scanned-databases=" + scannedDatabases
                    + ", last-expired=" + lastExpired
                    + ", last-scan-at=" + lastScanAt
                    + ", oldest-open-requested-at=" + oldestOpenRequestedAt
                    + ", last-error=" + lastError;
        }

        private static int count(Map<String, Integer> counts, String state) {
            Integer value = counts == null ? null : counts.get(state);
            return value == null ? 0 : value.intValue();
        }
    }

    private static final class Entry<T> {
        private volatile PlayerStateLoadState loadState = PlayerStateLoadState.NOT_REQUESTED;
        private volatile T snapshot;
        private volatile String sessionId;
        private volatile long leaseEpoch;
        private volatile long revision;
        private volatile boolean dirty;
        private volatile boolean heartbeatPending;
        private volatile String lastError;
        private volatile CompletableFuture<PlayerStateLoadState> activeLoadFuture;
    }
}

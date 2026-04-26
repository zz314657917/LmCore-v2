package cc.mcstory.lmcore.api;

public final class PlayerStateSyncOptions {
    public static final long DEFAULT_HANDOFF_WAIT_MILLIS = 5000L;
    public static final long DEFAULT_SESSION_LEASE_MILLIS = 60000L;

    private final String stateKey;
    private final boolean enableRedisInvalidation;
    private final boolean failFastWhenDatabaseUnavailable;
    private final long defaultFlushTimeoutMillis;
    private final long handoffWaitMillis;
    private final long sessionLeaseMillis;
    private final boolean explicitTimings;

    public PlayerStateSyncOptions(String stateKey,
                                  boolean enableRedisInvalidation,
                                  boolean failFastWhenDatabaseUnavailable,
                                  long defaultFlushTimeoutMillis) {
        this(stateKey, enableRedisInvalidation, failFastWhenDatabaseUnavailable,
                defaultFlushTimeoutMillis, DEFAULT_HANDOFF_WAIT_MILLIS, DEFAULT_SESSION_LEASE_MILLIS, false);
    }

    public PlayerStateSyncOptions(String stateKey,
                                  boolean enableRedisInvalidation,
                                  boolean failFastWhenDatabaseUnavailable,
                                  long defaultFlushTimeoutMillis,
                                  long handoffWaitMillis,
                                  long sessionLeaseMillis) {
        this(stateKey, enableRedisInvalidation, failFastWhenDatabaseUnavailable,
                defaultFlushTimeoutMillis, handoffWaitMillis, sessionLeaseMillis, true);
    }

    private PlayerStateSyncOptions(String stateKey,
                                   boolean enableRedisInvalidation,
                                   boolean failFastWhenDatabaseUnavailable,
                                   long defaultFlushTimeoutMillis,
                                   long handoffWaitMillis,
                                   long sessionLeaseMillis,
                                   boolean explicitTimings) {
        this.stateKey = stateKey;
        this.enableRedisInvalidation = enableRedisInvalidation;
        this.failFastWhenDatabaseUnavailable = failFastWhenDatabaseUnavailable;
        this.defaultFlushTimeoutMillis = defaultFlushTimeoutMillis;
        this.handoffWaitMillis = handoffWaitMillis;
        this.sessionLeaseMillis = sessionLeaseMillis;
        this.explicitTimings = explicitTimings;
    }

    public String stateKey() {
        return stateKey;
    }

    public boolean enableRedisInvalidation() {
        return enableRedisInvalidation;
    }

    public boolean failFastWhenDatabaseUnavailable() {
        return failFastWhenDatabaseUnavailable;
    }

    public long defaultFlushTimeoutMillis() {
        return defaultFlushTimeoutMillis;
    }

    public long handoffWaitMillis() {
        return handoffWaitMillis;
    }

    public long sessionLeaseMillis() {
        return sessionLeaseMillis;
    }

    public boolean explicitTimings() {
        return explicitTimings;
    }

    public PlayerStateSyncOptions withTimings(long handoffWaitMillis, long sessionLeaseMillis) {
        return new PlayerStateSyncOptions(
                stateKey,
                enableRedisInvalidation,
                failFastWhenDatabaseUnavailable,
                defaultFlushTimeoutMillis,
                handoffWaitMillis,
                sessionLeaseMillis,
                true
        );
    }
}

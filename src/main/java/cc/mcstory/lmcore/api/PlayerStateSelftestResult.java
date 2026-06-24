package cc.mcstory.lmcore.api;

public final class PlayerStateSelftestResult {
    private final boolean success;
    private final PlayerStateLoadState ensureState;
    private final PlayerStateSaveResult saveResult;
    private final boolean flushSucceeded;
    private final boolean releaseSucceeded;
    private final boolean persisted;
    private final boolean cleanupSucceeded;
    private final String pluginKey;
    private final String stateKey;
    private final String marker;
    private final int value;
    private final String error;

    public PlayerStateSelftestResult(boolean success,
                                     PlayerStateLoadState ensureState,
                                     PlayerStateSaveResult saveResult,
                                     boolean flushSucceeded,
                                     boolean releaseSucceeded,
                                     boolean persisted,
                                     boolean cleanupSucceeded,
                                     String pluginKey,
                                     String stateKey,
                                     String marker,
                                     int value,
                                     String error) {
        this.success = success;
        this.ensureState = ensureState;
        this.saveResult = saveResult;
        this.flushSucceeded = flushSucceeded;
        this.releaseSucceeded = releaseSucceeded;
        this.persisted = persisted;
        this.cleanupSucceeded = cleanupSucceeded;
        this.pluginKey = pluginKey;
        this.stateKey = stateKey;
        this.marker = marker;
        this.value = value;
        this.error = error;
    }

    public boolean isSuccess() {
        return success;
    }

    public PlayerStateLoadState getEnsureState() {
        return ensureState;
    }

    public PlayerStateSaveResult getSaveResult() {
        return saveResult;
    }

    public boolean isFlushSucceeded() {
        return flushSucceeded;
    }

    public boolean isReleaseSucceeded() {
        return releaseSucceeded;
    }

    public boolean isPersisted() {
        return persisted;
    }

    public boolean isCleanupSucceeded() {
        return cleanupSucceeded;
    }

    public String getPluginKey() {
        return pluginKey;
    }

    public String getStateKey() {
        return stateKey;
    }

    public String getMarker() {
        return marker;
    }

    public int getValue() {
        return value;
    }

    public String getError() {
        return error;
    }
}

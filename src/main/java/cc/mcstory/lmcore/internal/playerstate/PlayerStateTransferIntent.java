package cc.mcstory.lmcore.internal.playerstate;

import java.util.UUID;

final class PlayerStateTransferIntent {
    private final String pluginKey;
    private final String stateKey;
    private final String transferId;
    private final UUID playerId;
    private final String sourceServerId;
    private final String targetServerId;
    private final String state;
    private final String fencingToken;
    private final long requestedAt;
    private final long deadlineAt;
    private final Long preparedAt;
    private final Long committedAt;
    private final String errorCode;

    PlayerStateTransferIntent(String pluginKey,
                              String stateKey,
                              String transferId,
                              UUID playerId,
                              String sourceServerId,
                              String targetServerId,
                              String state,
                              String fencingToken,
                              long requestedAt,
                              long deadlineAt,
                              Long preparedAt,
                              Long committedAt,
                              String errorCode) {
        this.pluginKey = pluginKey;
        this.stateKey = stateKey;
        this.transferId = transferId;
        this.playerId = playerId;
        this.sourceServerId = sourceServerId;
        this.targetServerId = targetServerId;
        this.state = state;
        this.fencingToken = fencingToken;
        this.requestedAt = requestedAt;
        this.deadlineAt = deadlineAt;
        this.preparedAt = preparedAt;
        this.committedAt = committedAt;
        this.errorCode = errorCode;
    }

    String pluginKey() {
        return pluginKey;
    }

    String stateKey() {
        return stateKey;
    }

    String transferId() {
        return transferId;
    }

    UUID playerId() {
        return playerId;
    }

    String sourceServerId() {
        return sourceServerId;
    }

    String targetServerId() {
        return targetServerId;
    }

    String state() {
        return state;
    }

    String fencingToken() {
        return fencingToken;
    }

    long requestedAt() {
        return requestedAt;
    }

    long deadlineAt() {
        return deadlineAt;
    }

    Long preparedAt() {
        return preparedAt;
    }

    Long committedAt() {
        return committedAt;
    }

    String errorCode() {
        return errorCode;
    }
}

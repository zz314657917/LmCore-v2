package cc.mcstory.lmcore.api;

import org.bukkit.plugin.Plugin;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

public interface PlayerStateSyncService {
    <T> PlayerStateHandle<T> register(Plugin owner, PlayerStateStore<T> store, PlayerStateSyncOptions options);

    String statusMessage();

    List<String> statusLines();

    default List<String> playerStatusLines(UUID playerId) {
        if (playerId == null) {
            throw new IllegalArgumentException("playerId is null");
        }
        return Collections.singletonList("player-state diagnostics unavailable");
    }

    default List<String> playerTransferLines(UUID playerId, int limit) {
        if (playerId == null) {
            throw new IllegalArgumentException("playerId is null");
        }
        return Collections.singletonList("player-state transfer diagnostics unavailable");
    }

    default List<String> schemaLines() {
        return Collections.singletonList("player-state schema diagnostics unavailable");
    }

    default int runTransferReaper() {
        return 0;
    }

    default PlayerStateSelftestResult selftest(UUID playerId, long timeoutMillis) {
        return new PlayerStateSelftestResult(
                false,
                null,
                null,
                false,
                false,
                false,
                false,
                "LmCore",
                "lmcore-selftest",
                "",
                0,
                "player-state selftest unavailable"
        );
    }

    boolean releaseAll(UUID playerId, boolean flushFirst, long timeoutMillis);

    default boolean prepareTransfer(UUID playerId,
                                    String transferId,
                                    String targetServerId,
                                    long deadlineAt,
                                    long timeoutMillis) {
        return prepareTransfer(playerId, transferId, transferId, targetServerId, deadlineAt, timeoutMillis);
    }

    default boolean prepareTransfer(UUID playerId,
                                    String transferId,
                                    String fencingToken,
                                    String targetServerId,
                                    long deadlineAt,
                                    long timeoutMillis) {
        return releaseAll(playerId, true, timeoutMillis);
    }
}

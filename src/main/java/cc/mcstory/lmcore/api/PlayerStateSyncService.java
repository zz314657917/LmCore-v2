package cc.mcstory.lmcore.api;

import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.UUID;

public interface PlayerStateSyncService {
    <T> PlayerStateHandle<T> register(Plugin owner, PlayerStateStore<T> store, PlayerStateSyncOptions options);

    String statusMessage();

    List<String> statusLines();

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

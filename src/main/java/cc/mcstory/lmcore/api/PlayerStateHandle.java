package cc.mcstory.lmcore.api;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public interface PlayerStateHandle<T> {
    String pluginKey();

    String stateKey();

    CompletableFuture<PlayerStateLoadState> ensureLoaded(UUID playerId);

    PlayerStateLoadState loadState(UUID playerId);

    T snapshot(UUID playerId);

    void setSnapshot(UUID playerId, T snapshot);

    CompletableFuture<PlayerStateSaveResult> save(UUID playerId);

    boolean flush(UUID playerId, long timeoutMillis);

    boolean flushAll(long timeoutMillis);

    boolean release(UUID playerId, boolean flushFirst, long timeoutMillis);
}

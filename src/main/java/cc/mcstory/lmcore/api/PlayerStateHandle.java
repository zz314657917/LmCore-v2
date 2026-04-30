package cc.mcstory.lmcore.api;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public interface PlayerStateHandle<T> {
    String pluginKey();

    String stateKey();

    CompletableFuture<PlayerStateLoadState> ensureLoaded(UUID playerId);

    PlayerStateLoadState loadState(UUID playerId);

    /**
     * Returns the current local snapshot reference.
     *
     * <p>The returned object is not cloned by LmCore. Treat snapshots as immutable,
     * or create a defensive copy before mutating and pass the new object to
     * {@link #setSnapshot(UUID, Object)}.</p>
     */
    T snapshot(UUID playerId);

    /**
     * Stores a new local snapshot reference and marks it dirty.
     *
     * <p>LmCore persists this exact reference asynchronously. Callers must not
     * mutate the same object after passing it here unless they accept that later
     * mutations may be included in the in-flight save. Prefer immutable snapshot
     * objects or defensive copies for mutable collections.</p>
     */
    void setSnapshot(UUID playerId, T snapshot);

    /**
     * Asynchronously writes the current dirty snapshot.
     *
     * <p>The save contract is reference based: LmCore does not clone {@code T}
     * before invoking {@link PlayerStateStore#replace(java.sql.Connection, UUID, Object)}.</p>
     */
    CompletableFuture<PlayerStateSaveResult> save(UUID playerId);

    boolean flush(UUID playerId, long timeoutMillis);

    boolean flushAll(long timeoutMillis);

    boolean release(UUID playerId, boolean flushFirst, long timeoutMillis);
}

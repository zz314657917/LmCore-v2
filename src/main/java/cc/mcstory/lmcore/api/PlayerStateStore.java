package cc.mcstory.lmcore.api;

import java.sql.Connection;
import java.util.UUID;

public interface PlayerStateStore<T> {
    String stateKey();

    T load(Connection conn, UUID playerId) throws Exception;

    /**
     * Replaces the complete persisted snapshot using the transaction connection
     * owned by LmCore.
     *
     * <p>The {@code snapshot} argument is the same object reference supplied to
     * {@link PlayerStateHandle#setSnapshot(UUID, Object)}. Store implementations
     * should read all needed values during this call and must not retain or mutate
     * the reference after returning.</p>
     */
    void replace(Connection conn, UUID playerId, T snapshot) throws Exception;
}

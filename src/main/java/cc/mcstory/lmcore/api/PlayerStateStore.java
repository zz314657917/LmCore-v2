package cc.mcstory.lmcore.api;

import java.sql.Connection;
import java.util.UUID;

public interface PlayerStateStore<T> {
    String stateKey();

    T load(Connection conn, UUID playerId) throws Exception;

    void replace(Connection conn, UUID playerId, T snapshot) throws Exception;
}

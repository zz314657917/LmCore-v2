package cc.mcstory.lmcore.internal.playerstate;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.UUID;

final class PlayerStateSessionRepository {
    private final String pluginKey;
    private final String stateKey;

    PlayerStateSessionRepository(String pluginKey, String stateKey) {
        this.pluginKey = pluginKey;
        this.stateKey = stateKey;
    }

    SessionRow currentSessionRow(Connection connection, UUID playerId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT session_id, owner_server_id, load_state, touched_at, lease_epoch, transfer_id " +
                        "FROM lmcore_player_state_session WHERE plugin_key = ? AND state_key = ? AND player_uuid = ?")) {
            statement.setString(1, pluginKey);
            statement.setString(2, stateKey);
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

    void createTransferIntentIfAbsent(Connection connection,
                                      UUID playerId,
                                      String transferId,
                                      String fencingToken,
                                      String sourceServerId,
                                      String targetServerId,
                                      long requestedAt,
                                      long deadlineAt) throws SQLException {
        PlayerStateTransferIntentStore.createIfAbsent(connection, new PlayerStateTransferIntent(
                pluginKey,
                stateKey,
                transferId,
                playerId,
                sourceServerId,
                targetServerId,
                PlayerStateTransferIntentStore.STATE_REQUESTED,
                fencingToken,
                requestedAt,
                deadlineAt,
                null,
                null,
                null
        ));
    }

    boolean markSessionTransferReady(Connection connection,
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
            statement.setString(5, stateKey);
            statement.setString(6, playerId.toString());
            statement.setString(7, sessionId);
            statement.setLong(8, leaseEpoch);
            return statement.executeUpdate() > 0;
        }
    }

    PreparedTransferAcquireResult tryConsumePreparedTransfer(Connection connection,
                                                             UUID playerId,
                                                             SessionRow prepared,
                                                             String newSessionId,
                                                             String currentServerId,
                                                             long acquiredAt) throws SQLException {
        if (prepared.transferId == null) {
            return new PreparedTransferAcquireResult(false, 0L, "TRANSFER_ID_MISSING");
        }
        PlayerStateTransferIntent intent = PlayerStateTransferIntentStore.find(connection, pluginKey, stateKey, prepared.transferId);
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
        if (!currentServerId.equalsIgnoreCase(intent.targetServerId())) {
            return new PreparedTransferAcquireResult(false, 0L, "TRANSFER_TARGET_MISMATCH");
        }

        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_session " +
                        "SET session_id = ?, owner_server_id = ?, load_state = ?, acquired_at = ?, touched_at = ?, transfer_id = NULL, lease_epoch = lease_epoch + 1 " +
                        "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND owner_server_id = ? " +
                        "AND load_state = ? AND transfer_id = ? AND lease_epoch = ?")) {
            statement.setString(1, newSessionId);
            statement.setString(2, currentServerId);
            statement.setString(3, "LOADING");
            statement.setLong(4, acquiredAt);
            statement.setLong(5, acquiredAt);
            statement.setString(6, pluginKey);
            statement.setString(7, stateKey);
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

    SessionAcquireResult tryAcquireSession(Connection connection,
                                           UUID playerId,
                                           String sessionId,
                                           String currentServerId,
                                           long acquiredAt,
                                           long sessionLeaseMillis) throws SQLException {
        long staleBefore = acquiredAt - Math.max(1000L, sessionLeaseMillis);
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE lmcore_player_state_session SET session_id = ?, owner_server_id = ?, load_state = ?, acquired_at = ?, touched_at = ?, transfer_id = NULL, lease_epoch = lease_epoch + 1 " +
                        "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND (owner_server_id = ? OR touched_at <= ?)")) {
            update.setString(1, sessionId);
            update.setString(2, currentServerId);
            update.setString(3, "LOADING");
            update.setLong(4, acquiredAt);
            update.setLong(5, acquiredAt);
            update.setString(6, pluginKey);
            update.setString(7, stateKey);
            update.setString(8, playerId.toString());
            update.setString(9, currentServerId);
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
            insert.setString(2, stateKey);
            insert.setString(3, playerId.toString());
            insert.setString(4, sessionId);
            insert.setString(5, currentServerId);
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

    boolean touchSession(Connection connection, UUID playerId, String sessionId, long leaseEpoch, String loadState, long touchedAt) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_session SET load_state = ?, touched_at = ?, transfer_id = NULL " +
                        "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND lease_epoch = ?")) {
            statement.setString(1, loadState);
            statement.setLong(2, touchedAt);
            statement.setString(3, pluginKey);
            statement.setString(4, stateKey);
            statement.setString(5, playerId.toString());
            statement.setString(6, sessionId);
            statement.setLong(7, leaseEpoch);
            return statement.executeUpdate() > 0;
        }
    }

    boolean cancelPreparedTransfer(Connection connection,
                                   UUID playerId,
                                   String sessionId,
                                   long leaseEpoch,
                                   String transferId,
                                   long touchedAt) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_session SET load_state = ?, transfer_id = NULL, touched_at = ? " +
                        "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND lease_epoch = ? AND transfer_id = ?")) {
            statement.setString(1, "READY");
            statement.setLong(2, touchedAt);
            statement.setString(3, pluginKey);
            statement.setString(4, stateKey);
            statement.setString(5, playerId.toString());
            statement.setString(6, sessionId);
            statement.setLong(7, leaseEpoch);
            statement.setString(8, transferId);
            return statement.executeUpdate() > 0;
        }
    }

    boolean deleteSession(Connection connection, UUID playerId, String sessionId, long leaseEpoch) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM lmcore_player_state_session " +
                        "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND lease_epoch = ?")) {
            statement.setString(1, pluginKey);
            statement.setString(2, stateKey);
            statement.setString(3, playerId.toString());
            statement.setString(4, sessionId);
            statement.setLong(5, leaseEpoch);
            return statement.executeUpdate() > 0;
        }
    }

    boolean heartbeatSession(Connection connection, UUID playerId, String sessionId, long leaseEpoch, long touchedAt) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_session SET touched_at = ? " +
                        "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ? AND session_id = ? AND lease_epoch = ?")) {
            statement.setLong(1, touchedAt);
            statement.setString(2, pluginKey);
            statement.setString(3, stateKey);
            statement.setString(4, playerId.toString());
            statement.setString(5, sessionId);
            statement.setLong(6, leaseEpoch);
            return statement.executeUpdate() > 0;
        }
    }

    long currentRevision(Connection connection, UUID playerId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT revision FROM lmcore_player_state_revision WHERE plugin_key = ? AND state_key = ? AND player_uuid = ?")) {
            statement.setString(1, pluginKey);
            statement.setString(2, stateKey);
            statement.setString(3, playerId.toString());
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getLong(1) : 0L;
            }
        }
    }

    void upsertRevision(Connection connection, UUID playerId, long revision, String sessionId, String currentServerId, long updatedAt) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE lmcore_player_state_revision SET revision = ?, updated_at = ?, updated_by_server = ?, updated_by_session = ? " +
                        "WHERE plugin_key = ? AND state_key = ? AND player_uuid = ?")) {
            update.setLong(1, revision);
            update.setLong(2, updatedAt);
            update.setString(3, currentServerId);
            update.setString(4, sessionId);
            update.setString(5, pluginKey);
            update.setString(6, stateKey);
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
            insert.setString(2, stateKey);
            insert.setString(3, playerId.toString());
            insert.setLong(4, revision);
            insert.setLong(5, updatedAt);
            insert.setString(6, currentServerId);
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
                    retry.setString(3, currentServerId);
                    retry.setString(4, sessionId);
                    retry.setString(5, pluginKey);
                    retry.setString(6, stateKey);
                    retry.setString(7, playerId.toString());
                    if (retry.executeUpdate() > 0) {
                        return;
                    }
                }
                throw new SQLException("Failed to upsert player-state revision after duplicate-key retry for "
                        + pluginKey + "/" + stateKey + "/" + playerId);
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
}

final class SessionRow {
    final String sessionId;
    final String ownerServerId;
    final String loadState;
    final long touchedAt;
    final long leaseEpoch;
    final String transferId;

    SessionRow(String sessionId, String ownerServerId, String loadState, long touchedAt, long leaseEpoch, String transferId) {
        this.sessionId = sessionId;
        this.ownerServerId = ownerServerId;
        this.loadState = loadState;
        this.touchedAt = touchedAt;
        this.leaseEpoch = leaseEpoch;
        this.transferId = transferId;
    }
}

final class SessionAcquireResult {
    final boolean acquired;
    final long leaseEpoch;

    SessionAcquireResult(boolean acquired, long leaseEpoch) {
        this.acquired = acquired;
        this.leaseEpoch = leaseEpoch;
    }
}

final class PreparedTransferAcquireResult {
    final boolean acquired;
    final long leaseEpoch;
    final String errorCode;

    PreparedTransferAcquireResult(boolean acquired, long leaseEpoch, String errorCode) {
        this.acquired = acquired;
        this.leaseEpoch = leaseEpoch;
        this.errorCode = errorCode;
    }
}

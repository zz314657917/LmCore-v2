package cc.mcstory.lmcore.internal.playerstate;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.UUID;

final class PlayerStateTransferIntentStore {
    static final String STATE_REQUESTED = "REQUESTED";
    static final String STATE_READY = "READY";
    static final String STATE_COMMITTED = "COMMITTED";
    static final String STATE_FAILED = "FAILED";
    static final String STATE_EXPIRED = "EXPIRED";
    static final String ERROR_DEADLINE_EXPIRED = "DEADLINE_EXPIRED";

    private PlayerStateTransferIntentStore() {
    }

    static void ensureTable(Statement statement) throws SQLException {
        statement.execute("CREATE TABLE IF NOT EXISTS lmcore_player_state_transfer (" +
                "transfer_id VARCHAR(36) NOT NULL," +
                "player_uuid VARCHAR(36) NOT NULL," +
                "source_server_id VARCHAR(64) NOT NULL," +
                "target_server_id VARCHAR(64) NOT NULL," +
                "state VARCHAR(24) NOT NULL," +
                "fencing_token VARCHAR(64) NOT NULL," +
                "requested_at BIGINT NOT NULL," +
                "deadline_at BIGINT NOT NULL," +
                "prepared_at BIGINT," +
                "committed_at BIGINT," +
                "error_code VARCHAR(64)," +
                "PRIMARY KEY (transfer_id)) ENGINE=InnoDB");
    }

    static void create(Connection connection, PlayerStateTransferIntent intent) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO lmcore_player_state_transfer " +
                        "(transfer_id, player_uuid, source_server_id, target_server_id, state, fencing_token, " +
                        "requested_at, deadline_at, prepared_at, committed_at, error_code) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            statement.setString(1, intent.transferId());
            statement.setString(2, intent.playerId().toString());
            statement.setString(3, intent.sourceServerId());
            statement.setString(4, intent.targetServerId());
            statement.setString(5, intent.state());
            statement.setString(6, intent.fencingToken());
            statement.setLong(7, intent.requestedAt());
            statement.setLong(8, intent.deadlineAt());
            setNullableLong(statement, 9, intent.preparedAt());
            setNullableLong(statement, 10, intent.committedAt());
            statement.setString(11, intent.errorCode());
            statement.executeUpdate();
        }
    }

    static void createIfAbsent(Connection connection, PlayerStateTransferIntent intent) throws SQLException {
        try {
            create(connection, intent);
        } catch (SQLException exception) {
            if (!isDuplicateKey(exception)) {
                throw exception;
            }
        }
    }

    static PlayerStateTransferIntent find(Connection connection, String transferId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT transfer_id, player_uuid, source_server_id, target_server_id, state, fencing_token, " +
                        "requested_at, deadline_at, prepared_at, committed_at, error_code " +
                        "FROM lmcore_player_state_transfer WHERE transfer_id = ?")) {
            statement.setString(1, transferId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return null;
                }
                return read(resultSet);
            }
        }
    }

    static boolean updateState(Connection connection,
                               String transferId,
                               String expectedState,
                               String newState,
                               Long preparedAt,
                               Long committedAt,
                               String errorCode) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_transfer " +
                        "SET state = ?, prepared_at = ?, committed_at = ?, error_code = ? " +
                        "WHERE transfer_id = ? AND state = ?")) {
            statement.setString(1, newState);
            setNullableLong(statement, 2, preparedAt);
            setNullableLong(statement, 3, committedAt);
            statement.setString(4, errorCode);
            statement.setString(5, transferId);
            statement.setString(6, expectedState);
            return statement.executeUpdate() > 0;
        }
    }

    static int markExpired(Connection connection, long now) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_transfer SET state = ?, error_code = ? " +
                        "WHERE deadline_at <= ? AND state <> ? AND state <> ? AND state <> ?")) {
            statement.setString(1, STATE_EXPIRED);
            statement.setString(2, ERROR_DEADLINE_EXPIRED);
            statement.setLong(3, now);
            statement.setString(4, STATE_COMMITTED);
            statement.setString(5, STATE_FAILED);
            statement.setString(6, STATE_EXPIRED);
            return statement.executeUpdate();
        }
    }

    static boolean markReady(Connection connection, String transferId, long preparedAt) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_transfer SET state = ?, prepared_at = ?, error_code = NULL " +
                        "WHERE transfer_id = ? AND (state = ? OR state = ?)")) {
            statement.setString(1, STATE_READY);
            statement.setLong(2, preparedAt);
            statement.setString(3, transferId);
            statement.setString(4, STATE_REQUESTED);
            statement.setString(5, STATE_READY);
            return statement.executeUpdate() > 0;
        }
    }

    static boolean markFailed(Connection connection, String transferId, String errorCode) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_transfer SET state = ?, error_code = ? " +
                        "WHERE transfer_id = ? AND state <> ?")) {
            statement.setString(1, STATE_FAILED);
            statement.setString(2, errorCode);
            statement.setString(3, transferId);
            statement.setString(4, STATE_COMMITTED);
            return statement.executeUpdate() > 0;
        }
    }

    private static PlayerStateTransferIntent read(ResultSet resultSet) throws SQLException {
        return new PlayerStateTransferIntent(
                resultSet.getString("transfer_id"),
                UUID.fromString(resultSet.getString("player_uuid")),
                resultSet.getString("source_server_id"),
                resultSet.getString("target_server_id"),
                resultSet.getString("state"),
                resultSet.getString("fencing_token"),
                resultSet.getLong("requested_at"),
                resultSet.getLong("deadline_at"),
                nullableLong(resultSet, "prepared_at"),
                nullableLong(resultSet, "committed_at"),
                resultSet.getString("error_code")
        );
    }

    private static void setNullableLong(PreparedStatement statement, int index, Long value) throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.BIGINT);
            return;
        }
        statement.setLong(index, value);
    }

    private static Long nullableLong(ResultSet resultSet, String column) throws SQLException {
        long value = resultSet.getLong(column);
        return resultSet.wasNull() ? null : value;
    }

    private static boolean isDuplicateKey(SQLException exception) {
        SQLException current = exception;
        while (current != null) {
            String sqlState = current.getSQLState();
            String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase();
            if ("23505".equals(sqlState)
                    || current.getErrorCode() == 1062
                    || message.contains("duplicate")) {
                return true;
            }
            current = current.getNextException();
        }
        return false;
    }
}

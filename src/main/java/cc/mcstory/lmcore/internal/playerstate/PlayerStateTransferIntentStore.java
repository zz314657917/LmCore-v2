package cc.mcstory.lmcore.internal.playerstate;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
                "plugin_key VARCHAR(64) NOT NULL," +
                "state_key VARCHAR(64) NOT NULL," +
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
                "PRIMARY KEY (plugin_key, state_key, transfer_id)) ENGINE=InnoDB");
        ensureColumn(statement, "plugin_key", "VARCHAR(64) NOT NULL DEFAULT ''");
        ensureColumn(statement, "state_key", "VARCHAR(64) NOT NULL DEFAULT ''");
        ensureCompositePrimaryKey(statement);
    }

    static void create(Connection connection, PlayerStateTransferIntent intent) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO lmcore_player_state_transfer " +
                        "(plugin_key, state_key, transfer_id, player_uuid, source_server_id, target_server_id, state, fencing_token, " +
                        "requested_at, deadline_at, prepared_at, committed_at, error_code) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            statement.setString(1, intent.pluginKey());
            statement.setString(2, intent.stateKey());
            statement.setString(3, intent.transferId());
            statement.setString(4, intent.playerId().toString());
            statement.setString(5, intent.sourceServerId());
            statement.setString(6, intent.targetServerId());
            statement.setString(7, intent.state());
            statement.setString(8, intent.fencingToken());
            statement.setLong(9, intent.requestedAt());
            statement.setLong(10, intent.deadlineAt());
            setNullableLong(statement, 11, intent.preparedAt());
            setNullableLong(statement, 12, intent.committedAt());
            statement.setString(13, intent.errorCode());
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

    static PlayerStateTransferIntent find(Connection connection,
                                          String pluginKey,
                                          String stateKey,
                                          String transferId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT plugin_key, state_key, transfer_id, player_uuid, source_server_id, target_server_id, state, fencing_token, " +
                        "requested_at, deadline_at, prepared_at, committed_at, error_code " +
                        "FROM lmcore_player_state_transfer WHERE plugin_key = ? AND state_key = ? AND transfer_id = ?")) {
            statement.setString(1, pluginKey);
            statement.setString(2, stateKey);
            statement.setString(3, transferId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return null;
                }
                return read(resultSet);
            }
        }
    }

    static boolean updateState(Connection connection,
                               String pluginKey,
                               String stateKey,
                               String transferId,
                               String expectedState,
                               String newState,
                               Long preparedAt,
                               Long committedAt,
                               String errorCode) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_transfer " +
                        "SET state = ?, prepared_at = ?, committed_at = ?, error_code = ? " +
                        "WHERE plugin_key = ? AND state_key = ? AND transfer_id = ? AND state = ?")) {
            statement.setString(1, newState);
            setNullableLong(statement, 2, preparedAt);
            setNullableLong(statement, 3, committedAt);
            statement.setString(4, errorCode);
            statement.setString(5, pluginKey);
            statement.setString(6, stateKey);
            statement.setString(7, transferId);
            statement.setString(8, expectedState);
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

    static boolean markReady(Connection connection, String pluginKey, String stateKey, String transferId, long preparedAt) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_transfer SET state = ?, prepared_at = ?, error_code = NULL " +
                        "WHERE plugin_key = ? AND state_key = ? AND transfer_id = ? AND (state = ? OR state = ?)")) {
            statement.setString(1, STATE_READY);
            statement.setLong(2, preparedAt);
            statement.setString(3, pluginKey);
            statement.setString(4, stateKey);
            statement.setString(5, transferId);
            statement.setString(6, STATE_REQUESTED);
            statement.setString(7, STATE_READY);
            return statement.executeUpdate() > 0;
        }
    }

    static boolean markCommitted(Connection connection, String pluginKey, String stateKey, String transferId, long committedAt) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_transfer SET state = ?, committed_at = ?, error_code = NULL " +
                        "WHERE plugin_key = ? AND state_key = ? AND transfer_id = ? AND state = ?")) {
            statement.setString(1, STATE_COMMITTED);
            statement.setLong(2, committedAt);
            statement.setString(3, pluginKey);
            statement.setString(4, stateKey);
            statement.setString(5, transferId);
            statement.setString(6, STATE_READY);
            return statement.executeUpdate() > 0;
        }
    }

    static boolean markExpired(Connection connection, String pluginKey, String stateKey, String transferId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_transfer SET state = ?, error_code = ? " +
                        "WHERE plugin_key = ? AND state_key = ? AND transfer_id = ? AND state <> ? AND state <> ? AND state <> ?")) {
            statement.setString(1, STATE_EXPIRED);
            statement.setString(2, ERROR_DEADLINE_EXPIRED);
            statement.setString(3, pluginKey);
            statement.setString(4, stateKey);
            statement.setString(5, transferId);
            statement.setString(6, STATE_COMMITTED);
            statement.setString(7, STATE_FAILED);
            statement.setString(8, STATE_EXPIRED);
            return statement.executeUpdate() > 0;
        }
    }

    static boolean markFailed(Connection connection, String pluginKey, String stateKey, String transferId, String errorCode) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE lmcore_player_state_transfer SET state = ?, error_code = ? " +
                        "WHERE plugin_key = ? AND state_key = ? AND transfer_id = ? AND state <> ?")) {
            statement.setString(1, STATE_FAILED);
            statement.setString(2, errorCode);
            statement.setString(3, pluginKey);
            statement.setString(4, stateKey);
            statement.setString(5, transferId);
            statement.setString(6, STATE_COMMITTED);
            return statement.executeUpdate() > 0;
        }
    }

    static Map<String, Integer> countByState(Connection connection) throws SQLException {
        Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        counts.put(STATE_REQUESTED, 0);
        counts.put(STATE_READY, 0);
        counts.put(STATE_COMMITTED, 0);
        counts.put(STATE_FAILED, 0);
        counts.put(STATE_EXPIRED, 0);
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT state, COUNT(*) AS count FROM lmcore_player_state_transfer GROUP BY state");
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                counts.put(resultSet.getString("state"), resultSet.getInt("count"));
            }
        }
        return counts;
    }

    static String latestErrorSummary(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT plugin_key, state_key, transfer_id, state, error_code FROM lmcore_player_state_transfer " +
                        "WHERE error_code IS NOT NULL ORDER BY requested_at DESC LIMIT 1");
             ResultSet resultSet = statement.executeQuery()) {
            if (!resultSet.next()) {
                return "none";
            }
            return resultSet.getString("plugin_key")
                    + "/" + resultSet.getString("state_key")
                    + "/" + resultSet.getString("transfer_id")
                    + "/" + resultSet.getString("state")
                    + "/" + resultSet.getString("error_code");
        }
    }

    static Long oldestOpenRequestedAt(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT MIN(requested_at) AS oldest_requested_at FROM lmcore_player_state_transfer " +
                        "WHERE state = ? OR state = ?")) {
            statement.setString(1, STATE_REQUESTED);
            statement.setString(2, STATE_READY);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return null;
                }
                long value = resultSet.getLong("oldest_requested_at");
                return resultSet.wasNull() ? null : value;
            }
        }
    }


    static List<PlayerStateTransferIntent> listByPlayer(Connection connection, UUID playerId, int limit) throws SQLException {
        int actualLimit = Math.max(1, Math.min(limit, 50));
        List<PlayerStateTransferIntent> intents = new ArrayList<PlayerStateTransferIntent>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT plugin_key, state_key, transfer_id, player_uuid, source_server_id, target_server_id, state, fencing_token, " +
                        "requested_at, deadline_at, prepared_at, committed_at, error_code " +
                        "FROM lmcore_player_state_transfer WHERE player_uuid = ? ORDER BY requested_at DESC, transfer_id DESC LIMIT ?")) {
            statement.setString(1, playerId.toString());
            statement.setInt(2, actualLimit);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    intents.add(read(resultSet));
                }
            }
        }
        return intents;
    }

    private static PlayerStateTransferIntent read(ResultSet resultSet) throws SQLException {
        return new PlayerStateTransferIntent(
                resultSet.getString("plugin_key"),
                resultSet.getString("state_key"),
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

    private static void ensureColumn(Statement statement, String columnName, String definition) throws SQLException {
        try {
            statement.execute("ALTER TABLE lmcore_player_state_transfer ADD COLUMN " + columnName + " " + definition);
        } catch (SQLException exception) {
            if (!isDuplicateColumn(exception)) {
                throw exception;
            }
        }
    }

    private static void ensureCompositePrimaryKey(Statement statement) throws SQLException {
        if (hasCompositePrimaryKey(statement)) {
            return;
        }
        try {
            statement.execute("ALTER TABLE lmcore_player_state_transfer DROP PRIMARY KEY");
        } catch (SQLException exception) {
            if (!isMissingPrimaryKey(exception)) {
                throw exception;
            }
        }
        try {
            statement.execute("ALTER TABLE lmcore_player_state_transfer ADD PRIMARY KEY (plugin_key, state_key, transfer_id)");
        } catch (SQLException exception) {
            if (!isDuplicatePrimaryKey(exception)) {
                throw exception;
            }
        }
    }

    private static boolean hasCompositePrimaryKey(Statement statement) throws SQLException {
        Set<String> columns = primaryKeyColumns(statement, "lmcore_player_state_transfer");
        if (columns.isEmpty()) {
            columns = primaryKeyColumns(statement, "LMCORE_PLAYER_STATE_TRANSFER");
        }
        return columns.size() == 3
                && columns.contains("PLUGIN_KEY")
                && columns.contains("STATE_KEY")
                && columns.contains("TRANSFER_ID");
    }

    private static Set<String> primaryKeyColumns(Statement statement, String tableName) throws SQLException {
        Set<String> columns = new HashSet<String>();
        String catalog = statement.getConnection().getCatalog();
        try (ResultSet resultSet = statement.getConnection().getMetaData().getPrimaryKeys(catalog, null, tableName)) {
            while (resultSet.next()) {
                String column = resultSet.getString("COLUMN_NAME");
                if (column != null) {
                    columns.add(column.toUpperCase());
                }
            }
        }
        return columns;
    }

    private static boolean isDuplicateColumn(SQLException exception) {
        SQLException current = exception;
        while (current != null) {
            String sqlState = current.getSQLState();
            String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase();
            if ("42S21".equals(sqlState)
                    || current.getErrorCode() == 1060
                    || current.getErrorCode() == 42121
                    || message.contains("duplicate column")
                    || message.contains("column already exists")) {
                return true;
            }
            current = current.getNextException();
        }
        return false;
    }

    private static boolean isMissingPrimaryKey(SQLException exception) {
        SQLException current = exception;
        while (current != null) {
            String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase();
            if (message.contains("can't drop")
                    || message.contains("cannot drop")
                    || message.contains("not found")
                    || message.contains("does not exist")
                    || message.contains("primary key not found")) {
                return true;
            }
            current = current.getNextException();
        }
        return false;
    }

    private static boolean isDuplicatePrimaryKey(SQLException exception) {
        SQLException current = exception;
        while (current != null) {
            String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase();
            if (message.contains("multiple primary")
                    || message.contains("more than one primary")
                    || message.contains("already exists")) {
                return true;
            }
            current = current.getNextException();
        }
        return false;
    }
}

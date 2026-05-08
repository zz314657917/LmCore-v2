package cc.mcstory.lmcore.internal.playerstate;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;

final class PlayerStateCoordinatorSchema {
    private static final String SESSION_TABLE = "lmcore_player_state_session";
    private static final String REVISION_TABLE = "lmcore_player_state_revision";
    private static final String TRANSFER_TABLE = "lmcore_player_state_transfer";
    private static final String[] SESSION_COLUMNS = new String[]{
            "plugin_key", "state_key", "player_uuid", "session_id", "owner_server_id",
            "load_state", "acquired_at", "touched_at", "lease_epoch", "transfer_id"
    };
    private static final String[] REVISION_COLUMNS = new String[]{
            "plugin_key", "state_key", "player_uuid", "revision", "updated_at",
            "updated_by_server", "updated_by_session"
    };
    private static final String[] TRANSFER_COLUMNS = new String[]{
            "plugin_key", "state_key", "transfer_id", "player_uuid", "source_server_id",
            "target_server_id", "state", "fencing_token", "requested_at", "deadline_at",
            "prepared_at", "committed_at", "error_code"
    };
    private static final String[] SESSION_PRIMARY_KEY = new String[]{"plugin_key", "state_key", "player_uuid"};
    private static final String[] REVISION_PRIMARY_KEY = new String[]{"plugin_key", "state_key", "player_uuid"};
    private static final String[] TRANSFER_PRIMARY_KEY = new String[]{"plugin_key", "state_key", "transfer_id"};

    private PlayerStateCoordinatorSchema() {
    }

    static void ensure(Connection connection, boolean autoMigrate) throws SQLException {
        if (autoMigrate) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE TABLE IF NOT EXISTS lmcore_player_state_session (" +
                        "plugin_key VARCHAR(64) NOT NULL," +
                        "state_key VARCHAR(64) NOT NULL," +
                        "player_uuid VARCHAR(36) NOT NULL," +
                        "session_id VARCHAR(36) NOT NULL," +
                        "owner_server_id VARCHAR(64) NOT NULL," +
                        "load_state VARCHAR(16) NOT NULL," +
                        "acquired_at BIGINT NOT NULL," +
                        "touched_at BIGINT NOT NULL," +
                        "lease_epoch BIGINT NOT NULL DEFAULT 0," +
                        "transfer_id VARCHAR(36)," +
                        "PRIMARY KEY (plugin_key, state_key, player_uuid)) ENGINE=InnoDB");
                ensureSessionLeaseEpochColumn(statement);
                ensureSessionTransferIdColumn(statement);
                statement.execute("CREATE TABLE IF NOT EXISTS lmcore_player_state_revision (" +
                        "plugin_key VARCHAR(64) NOT NULL," +
                        "state_key VARCHAR(64) NOT NULL," +
                        "player_uuid VARCHAR(36) NOT NULL," +
                        "revision BIGINT NOT NULL," +
                        "updated_at BIGINT NOT NULL," +
                        "updated_by_server VARCHAR(64) NOT NULL," +
                        "updated_by_session VARCHAR(36) NOT NULL," +
                        "PRIMARY KEY (plugin_key, state_key, player_uuid)) ENGINE=InnoDB");
                PlayerStateTransferIntentStore.ensureTable(statement);
            }
            return;
        }

        Report report = inspect(connection);
        if (!report.valid()) {
            throw new IllegalStateException("player-state schema invalid and player-state.schema-auto-migrate=false: "
                    + report.problemSummary());
        }
    }

    static Report inspect(Connection connection) throws SQLException {
        Report report = new Report();
        inspectTable(connection, report, SESSION_TABLE, SESSION_COLUMNS, SESSION_PRIMARY_KEY);
        inspectTable(connection, report, REVISION_TABLE, REVISION_COLUMNS, REVISION_PRIMARY_KEY);
        inspectTable(connection, report, TRANSFER_TABLE, TRANSFER_COLUMNS, TRANSFER_PRIMARY_KEY);
        return report;
    }

    private static void inspectTable(Connection connection,
                                     Report report,
                                     String tableName,
                                     String[] requiredColumns,
                                     String[] requiredPrimaryKey) throws SQLException {
        Set<String> columns = tableColumns(connection, tableName);
        if (columns.isEmpty()) {
            report.addLine(tableName + ": missing");
            report.addProblem(tableName + " missing");
            return;
        }

        List<String> missingColumns = new ArrayList<String>();
        for (String requiredColumn : requiredColumns) {
            if (!columns.contains(requiredColumn.toUpperCase(Locale.ENGLISH))) {
                missingColumns.add(requiredColumn);
            }
        }

        List<String> primaryKey = primaryKeyColumns(connection, tableName);
        boolean primaryKeyOk = primaryKeyMatches(primaryKey, requiredPrimaryKey);
        StringBuilder line = new StringBuilder();
        line.append(tableName)
                .append(": columns=")
                .append(missingColumns.isEmpty() ? "ok" : "missing " + joinValues(missingColumns))
                .append(", primary-key=")
                .append(primaryKey.isEmpty() ? "missing" : joinValues(primaryKey));
        report.addLine(line.toString());

        if (!missingColumns.isEmpty()) {
            report.addProblem(tableName + " missing columns " + joinValues(missingColumns));
        }
        if (!primaryKeyOk) {
            report.addProblem(tableName + " primary-key expected " + joinValues(requiredPrimaryKey)
                    + " but was " + (primaryKey.isEmpty() ? "missing" : joinValues(primaryKey)));
        }
    }

    private static Set<String> tableColumns(Connection connection, String tableName) throws SQLException {
        Set<String> columns = new HashSet<String>();
        for (String catalog : catalogCandidates(connection)) {
            for (String candidate : tableNameCandidates(tableName)) {
                columns.clear();
                try (ResultSet resultSet = connection.getMetaData().getColumns(catalog, null, candidate, null)) {
                    while (resultSet.next()) {
                        String column = resultSet.getString("COLUMN_NAME");
                        if (column != null) {
                            columns.add(column.toUpperCase(Locale.ENGLISH));
                        }
                    }
                }
                if (!columns.isEmpty()) {
                    return new HashSet<String>(columns);
                }
            }
        }
        return new HashSet<String>();
    }

    private static List<String> primaryKeyColumns(Connection connection, String tableName) throws SQLException {
        for (String catalog : catalogCandidates(connection)) {
            for (String candidate : tableNameCandidates(tableName)) {
                TreeMap<Short, String> ordered = new TreeMap<Short, String>();
                try (ResultSet resultSet = connection.getMetaData().getPrimaryKeys(catalog, null, candidate)) {
                    while (resultSet.next()) {
                        String column = resultSet.getString("COLUMN_NAME");
                        if (column != null) {
                            ordered.put(resultSet.getShort("KEY_SEQ"), column.toUpperCase(Locale.ENGLISH));
                        }
                    }
                }
                if (!ordered.isEmpty()) {
                    return new ArrayList<String>(ordered.values());
                }
            }
        }
        return new ArrayList<String>();
    }

    private static List<String> catalogCandidates(Connection connection) throws SQLException {
        List<String> catalogs = new ArrayList<String>();
        String catalog = connection.getCatalog();
        if (catalog != null && !catalog.trim().isEmpty()) {
            catalogs.add(catalog);
        }
        catalogs.add(null);
        return catalogs;
    }

    private static List<String> tableNameCandidates(String tableName) {
        List<String> names = new ArrayList<String>();
        names.add(tableName);
        names.add(tableName.toUpperCase(Locale.ENGLISH));
        names.add(tableName.toLowerCase(Locale.ENGLISH));
        return names;
    }

    private static boolean primaryKeyMatches(List<String> actual, String[] expected) {
        if (actual.size() != expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (!actual.get(i).equals(expected[i].toUpperCase(Locale.ENGLISH))) {
                return false;
            }
        }
        return true;
    }

    private static void ensureSessionLeaseEpochColumn(Statement statement) throws SQLException {
        try {
            statement.execute("ALTER TABLE lmcore_player_state_session " +
                    "ADD COLUMN lease_epoch BIGINT NOT NULL DEFAULT 0");
        } catch (SQLException exception) {
            if (!isDuplicateColumn(exception)) {
                throw exception;
            }
        }
    }

    private static void ensureSessionTransferIdColumn(Statement statement) throws SQLException {
        try {
            statement.execute("ALTER TABLE lmcore_player_state_session " +
                    "ADD COLUMN transfer_id VARCHAR(36)");
        } catch (SQLException exception) {
            if (!isDuplicateColumn(exception)) {
                throw exception;
            }
        }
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

    private static String joinValues(List<String> values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (builder.length() > 0) {
                builder.append(',');
            }
            builder.append(value);
        }
        return builder.toString();
    }

    private static String joinValues(String[] values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (builder.length() > 0) {
                builder.append(',');
            }
            builder.append(value);
        }
        return builder.toString();
    }

    static final class Report {
        final List<String> lines = new ArrayList<String>();
        private final List<String> problems = new ArrayList<String>();

        private void addLine(String line) {
            lines.add(line);
        }

        private void addProblem(String problem) {
            problems.add(problem);
        }

        boolean valid() {
            return problems.isEmpty();
        }

        String problemSummary() {
            return joinValues(problems);
        }
    }
}

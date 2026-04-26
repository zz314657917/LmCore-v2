package cc.mcstory.lmcore.api;

import java.sql.Connection;
import java.sql.SQLException;

public interface DatabaseService {
    boolean isEnabled();

    boolean isAvailable();

    Connection getConnection() throws SQLException;

    boolean testConnection();

    String jdbcUrl();

    String driverClassName();

    String statusMessage();
}

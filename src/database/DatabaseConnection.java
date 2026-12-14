package database;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

/**
 * Manages MySQL JDBC connections for SmartPark Pro.
 * Reads connection settings from environment variables or config/db.properties.
 * No sensitive credentials are hardcoded in source code.
 */
public final class DatabaseConnection {

    public static final String CONFIG_FILE_PATH = "config/db.properties";
    public static final String MYSQL_DRIVER_CLASS = "com.mysql.cj.jdbc.Driver";

    private static final String DEFAULT_HOST = "localhost";
    private static final String DEFAULT_PORT = "3306";
    private static final String DEFAULT_DB_NAME = "smartpark_pro";

    private DatabaseConnection() {
    }

    /**
     * Loads the MySQL Connector/J driver explicitly so missing classpath issues are clear.
     */
    public static void ensureDriverLoaded() throws SQLException {
        try {
            Class.forName(MYSQL_DRIVER_CLASS);
        } catch (ClassNotFoundException e) {
            throw new SQLException(
                    "MySQL JDBC Driver not found. Ensure mysql-connector-j-*.jar in lib/ is on the classpath.", e);
        }
    }

    /**
     * Opens a JDBC connection to the configured smartpark_pro database.
     */
    public static Connection getConnection() throws SQLException {
        DbConfig config = loadConfig();
        ensureDriverLoaded();
        return DriverManager.getConnection(config.buildDatabaseUrl(), config.user, config.password);
    }

    /**
     * Opens a JDBC connection to the MySQL server without selecting a schema.
     * Used by DatabaseInitializer to create the database if it does not exist.
     */
    public static Connection getServerConnection() throws SQLException {
        DbConfig config = loadConfig();
        ensureDriverLoaded();
        return DriverManager.getConnection(config.buildServerUrl(), config.user, config.password);
    }

    public static String getDatabaseName() throws SQLException {
        return loadConfig().databaseName;
    }

    public static String getMaskedJdbcUrl() throws SQLException {
        return loadConfig().buildDatabaseUrl();
    }

    /**
     * Verifies whether a connection to the configured database can be established.
     */
    public static boolean testConnection() {
        try (Connection conn = getConnection()) {
            return conn != null && !conn.isClosed() && conn.isValid(3);
        } catch (SQLException e) {
            return false;
        }
    }

    private static DbConfig loadConfig() throws SQLException {
        Properties props = new Properties();
        File configFile = new File(CONFIG_FILE_PATH);
        if (configFile.exists()) {
            try (FileInputStream fis = new FileInputStream(configFile)) {
                props.load(fis);
            } catch (IOException e) {
                throw new SQLException("Failed to read database configuration file: " + CONFIG_FILE_PATH, e);
            }
        }

        String host = resolveSetting("SMARTPARK_DB_HOST", props, "db.host", DEFAULT_HOST);
        String port = resolveSetting("SMARTPARK_DB_PORT", props, "db.port", DEFAULT_PORT);
        String dbName = resolveSetting("SMARTPARK_DB_NAME", props, "db.name", DEFAULT_DB_NAME);
        String user = resolveSetting("SMARTPARK_DB_USER", props, "db.user", null);
        String password = resolveSettingAllowEmpty("SMARTPARK_DB_PASSWORD", props, "db.password");
        String useSSL = resolveSetting("SMARTPARK_DB_USE_SSL", props, "db.useSSL", "false");
        String allowPublicKeyRetrieval = resolveSetting(
                "SMARTPARK_DB_ALLOW_PKR", props, "db.allowPublicKeyRetrieval", "true");
        String serverTimezone = resolveSetting("SMARTPARK_DB_TIMEZONE", props, "db.serverTimezone", "UTC");

        if (!dbName.matches("[a-zA-Z0-9_]+")) {
            throw new SQLException("Invalid database name '" + dbName + "'. Use alphanumeric and underscore only.");
        }
        if (user == null || user.isEmpty()) {
            throw new SQLException(
                    "Database username not configured. Copy config/db.properties.example to config/db.properties "
                            + "or set SMARTPARK_DB_USER and SMARTPARK_DB_PASSWORD environment variables.");
        }
        if (password == null) {
            throw new SQLException(
                    "Database password property missing. Set db.password in config/db.properties "
                            + "or set SMARTPARK_DB_PASSWORD environment variable.");
        }

        return new DbConfig(host, port, dbName, user, password, useSSL, allowPublicKeyRetrieval, serverTimezone);
    }

    private static String resolveSetting(String envKey, Properties props, String propKey, String defaultValue) {
        String env = System.getenv(envKey);
        if (env != null && !env.trim().isEmpty()) {
            return env.trim();
        }
        String prop = props.getProperty(propKey);
        if (prop != null && !prop.trim().isEmpty()) {
            return prop.trim();
        }
        return defaultValue;
    }

    private static String resolveSettingAllowEmpty(String envKey, Properties props, String propKey) {
        String env = System.getenv(envKey);
        if (env != null) {
            return env;
        }
        return props.getProperty(propKey);
    }

    private static final class DbConfig {
        private final String host;
        private final String port;
        private final String databaseName;
        private final String user;
        private final String password;
        private final String useSSL;
        private final String allowPublicKeyRetrieval;
        private final String serverTimezone;

        private DbConfig(
                String host,
                String port,
                String databaseName,
                String user,
                String password,
                String useSSL,
                String allowPublicKeyRetrieval,
                String serverTimezone) {
            this.host = host;
            this.port = port;
            this.databaseName = databaseName;
            this.user = user;
            this.password = password;
            this.useSSL = useSSL;
            this.allowPublicKeyRetrieval = allowPublicKeyRetrieval;
            this.serverTimezone = serverTimezone;
        }

        private String buildServerUrl() {
            return String.format(
                    "jdbc:mysql://%s:%s/?useSSL=%s&allowPublicKeyRetrieval=%s&serverTimezone=%s",
                    host, port, useSSL, allowPublicKeyRetrieval, serverTimezone);
        }

        private String buildDatabaseUrl() {
            return String.format(
                    "jdbc:mysql://%s:%s/%s?useSSL=%s&allowPublicKeyRetrieval=%s&serverTimezone=%s",
                    host, port, databaseName, useSSL, allowPublicKeyRetrieval, serverTimezone);
        }
    }
}

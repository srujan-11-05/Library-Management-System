package com.librarymanagement.config;

import java.io.IOException;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Properties;

public final class DBConnection {

    private static final String CONFIG_RESOURCE = "/db.properties";

    private DBConnection() {
    }

    public static Connection getConnection() throws SQLException {

        Properties properties = loadProperties();

        // Read database URL from environment variable first.
        // If unavailable, use db.properties.
        String jdbcUrl = System.getenv("DB_URL");

        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            jdbcUrl = properties.getProperty("db.url");
        }

        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            throw new SQLException(
                    "Database URL is missing. Set DB_URL or configure db.url in "
                            + CONFIG_RESOURCE + "."
            );
        }

        String username = requiredEnvironmentVariable("DB_USERNAME");
        String password = requiredEnvironmentVariable("DB_PASSWORD");
        System.out.println("Database username configured: " + username);
        System.out.println("Database host configured: " + jdbcUrl);
        try {
            Class.forName("org.postgresql.Driver");
        } catch (ClassNotFoundException exception) {
            throw new SQLException(
                    "PostgreSQL JDBC driver is unavailable. Build the backend with Maven first.",
                    exception
            );
        }

        try {
            return DriverManager.getConnection(jdbcUrl, username, password);
        } catch (SQLException exception) {
            throw new SQLException(
                    describeConnectionFailure(exception),
                    exception.getSQLState(),
                    exception.getErrorCode(),
                    exception
            );
        }
    }

    public static void verifyConnection() throws SQLException {

        try (Connection connection = getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT 1");
             ResultSet result = statement.executeQuery()) {

            if (!result.next() || result.getInt(1) != 1) {
                throw new SQLException(
                        "PostgreSQL connectivity check returned an unexpected result."
                );
            }
        }
    }

    static String describeConnectionFailure(SQLException exception) {

        String sqlState = exception.getSQLState();
        String stateLabel = sqlState == null ? "unknown" : sqlState;
        String diagnosis;

        if ("28P01".equals(sqlState) || "28000".equals(sqlState)) {

            diagnosis = "PostgreSQL rejected authentication. "
                    + "Verify DB_USERNAME and DB_PASSWORD.";

        } else if ("3D000".equals(sqlState)) {

            diagnosis = "The requested database does not exist. "
                    + "Check DB_URL or db.url in /db.properties.";

        } else if ("42501".equals(sqlState)) {

            diagnosis = "The database role does not have permission for this operation. "
                    + "Check its database privileges.";

        } else if (sqlState != null && sqlState.startsWith("08")) {

            diagnosis = "PostgreSQL could not establish or maintain the connection. "
                    + "Check the configured host and port, SSL settings, and server logs.";

        } else {

            diagnosis = "Check the configured JDBC URL and PostgreSQL server logs. "
                    + "Database credentials are not included in this diagnostic.";
        }

        return "PostgreSQL connection failed (SQLSTATE "
                + stateLabel + "): " + diagnosis;
    }

    private static Properties loadProperties() throws SQLException {

        Properties properties = new Properties();

        try (InputStream input =
                     DBConnection.class.getResourceAsStream(CONFIG_RESOURCE)) {

            if (input == null) {
                throw new SQLException(
                        "Database configuration resource "
                                + CONFIG_RESOURCE + " was not found."
                );
            }

            properties.load(input);

        } catch (IOException exception) {

            throw new SQLException(
                    "Could not read database configuration resource "
                            + CONFIG_RESOURCE + ".",
                    exception
            );
        }

        return properties;
    }

    private static String requiredEnvironmentVariable(String name)
            throws SQLException {

        String value = System.getenv(name);

        if (value == null || value.isBlank()) {
            throw new SQLException(
                    "Required environment variable " + name + " is not set."
            );
        }

        return value;
    }
}
package com.decathlon.tzatziki.spring.jpa.parallel;

import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The clones of a PostgreSQL database, created on demand from its state at the end of the startup of the application.
 */
@Slf4j
class LaneDatabases {

    private static final Pattern URL = Pattern.compile("(jdbc:(?:[^:/]+:)*postgresql://[^/]+/)([^?]+)(\\?.*)?");
    private static final String OBJECT_IN_USE = "55006";
    private static final int MAX_ATTEMPTS = 10;

    private final HikariDataSource original;
    private final String server;
    private final String database;
    private final String parameters;
    // unique, since several JVMs could be using the same server
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final Map<Integer, String> clones = new HashMap<>();
    private volatile boolean cloned;

    LaneDatabases(String beanName, HikariDataSource original) {
        Matcher url = URL.matcher(String.valueOf(original.getJdbcUrl()));
        if (!url.matches()) {
            throw new IllegalStateException("the datasource '%s' can't be isolated to run the scenarios in parallel: only the urls like jdbc:postgresql://host/database are supported"
                    .formatted(beanName));
        }
        this.original = original;
        this.server = url.group(1);
        this.database = url.group(2);
        this.parameters = parametersOf(original);
    }

    /**
     * @return what identifies the database of a pool: several of them can use the same one with different parameters
     */
    static String databaseOf(HikariDataSource dataSource) {
        return String.valueOf(dataSource.getJdbcUrl()).split("\\?", 2)[0];
    }

    private static String parametersOf(HikariDataSource dataSource) {
        String url = dataSource.getJdbcUrl();
        return url.contains("?") ? url.substring(url.indexOf('?')) : "";
    }

    boolean isCloned() {
        return cloned;
    }

    synchronized String urlOf(int lane, HikariDataSource dataSource) {
        cloned = true;
        return server + clones.computeIfAbsent(lane, this::createClone) + parametersOf(dataSource);
    }

    private String createClone(int lane) {
        // PostgreSQL truncates the names after 63 characters
        String clone = "%s_lane%d_%s".formatted(database.substring(0, Math.min(database.length(), 40)), lane, suffix);
        try (Connection connection = connectToServer()) {
            for (int attempt = 1; ; attempt++) {
                disconnectFromOriginal(connection);
                try {
                    execute(connection, "CREATE DATABASE %s TEMPLATE %s".formatted(quote(clone), quote(database)));
                    return clone;
                } catch (SQLException e) {
                    if (!OBJECT_IN_USE.equals(e.getSQLState()) || attempt == MAX_ATTEMPTS) {
                        throw e;
                    }
                    log.debug("the database {} is still being used, retrying to clone it", database);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("couldn't clone the database '%s' for the lane %d".formatted(database, lane), e);
        }
    }

    private void disconnectFromOriginal(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = ?")) {
            statement.setString(1, database);
            statement.execute();
        }
    }

    synchronized void drop() {
        if (clones.isEmpty()) {
            return;
        }
        try (Connection connection = connectToServer()) {
            for (String clone : clones.values()) {
                execute(connection, "DROP DATABASE IF EXISTS %s WITH (FORCE)".formatted(quote(clone)));
            }
        } catch (SQLException e) {
            log.debug("couldn't drop the databases of the lanes, the server is probably already stopped", e);
        }
    }

    private Connection connectToServer() throws SQLException {
        return DriverManager.getConnection(server + "postgres" + parameters, original.getUsername(), original.getPassword());
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static String quote(String identifier) {
        return '"' + identifier.replace("\"", "\"\"") + '"';
    }
}

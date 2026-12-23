package com.decathlon.tzatziki.spring.jpa.parallel;

import com.decathlon.tzatziki.utils.Lane;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Uses the original database while the application starts, then the one of the lane bound to the current thread.
 */
class LaneRoutingDataSource extends DelegatingDataSource {

    private final HikariDataSource original;
    private final LaneDatabases databases;
    private final Map<Integer, HikariDataSource> lanes = new ConcurrentHashMap<>();

    LaneRoutingDataSource(HikariDataSource original, LaneDatabases databases) {
        super(original);
        this.original = original;
        this.databases = databases;
        // PostgreSQL can't clone a database that is being used
        original.setMinimumIdle(0);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return current().getConnection();
    }

    @Override
    @SuppressWarnings("deprecation") // the HikariCP pools don't support it either
    public Connection getConnection(String username, String password) throws SQLException {
        return current().getConnection(username, password);
    }

    private HikariDataSource current() {
        if (Lane.isBound()) {
            return lanes.computeIfAbsent(Lane.current(), this::createPool);
        }
        if (databases.isCloned()) {
            throw new IllegalStateException("the database was accessed from the thread '%s' which belongs to no scenario: it can't be routed to the right one. Propagate the lane with Lane.wrap(...) or run this scenario serially"
                    .formatted(Thread.currentThread().getName()));
        }
        return original;
    }

    private HikariDataSource createPool(int lane) {
        String url = databases.urlOf(lane, original);
        HikariConfig config = new HikariConfig();
        original.copyStateTo(config);
        config.setJdbcUrl(url);
        config.setPoolName("%s-lane-%d".formatted(original.getPoolName() == null ? "HikariPool" : original.getPoolName(), lane));
        config.setMinimumIdle(1);
        return new HikariDataSource(config);
    }

    void closeLanes() {
        lanes.values().forEach(HikariDataSource::close);
    }
}

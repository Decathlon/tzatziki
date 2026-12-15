package com.decathlon.tzatziki.utils;

import lombok.SneakyThrows;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class DatabaseCleaner {
    /**
     * This field is a default for tables not to clean. Used to keep them filtered out even after a reset filter call
     */
    private static final List<String> DEFAULT_TABLES_NOT_TO_BE_CLEANED = List.of("flyway_schema_history");
    private static final List<String> TABLES_NOT_TO_BE_CLEANED = new ArrayList<>(DEFAULT_TABLES_NOT_TO_BE_CLEANED);

    private static final String TABLES_OF_SCHEMA = """
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = ? AND c.relkind IN ('r', 'p')
            """;

    /**
     * Flags the tables owning a serial or identity sequence that has been used since it was created or last restarted.
     * The CASE prevents the planner from calling pg_sequence_last_value on non-sequence relations (e.g. TOAST tables).
     */
    private static final String SEQUENCE_USED_QUERY = """
            SELECT c.relname, EXISTS (
                SELECT 1 FROM pg_depend d
                JOIN pg_class s ON s.oid = d.objid AND s.relkind = 'S'
                WHERE d.classid = 'pg_class'::regclass AND d.refclassid = 'pg_class'::regclass
                  AND d.refobjid = c.oid AND d.deptype IN ('a', 'i')
                  AND CASE WHEN s.relkind = 'S' THEN pg_sequence_last_value(s.oid) END IS NOT NULL
            )
            """ + TABLES_OF_SCHEMA;

    /**
     * Flags the tables having at least one trigger to toggle: disabled ones to enable (=), or enabled ones to disable (<>).
     */
    private static final String TRIGGER_TO_TOGGLE_QUERY = """
            SELECT c.relname, EXISTS (SELECT 1 FROM pg_trigger t WHERE t.tgrelid = c.oid AND t.tgenabled %s 'D')
            """ + TABLES_OF_SCHEMA;

    /**
     * Add a list of tables that won't be cleaned by autoclean mechanism.
     *
     * @param tables
     */
    public static void addToTablesNotToBeCleaned(List<String> tables) {
        TABLES_NOT_TO_BE_CLEANED.addAll(tables);
    }

    /**
     * Add a tables that won't be cleaned by autoclean mechanism.
     *
     * @param tables
     */
    public static void addToTablesNotToBeCleaned(String... tables) {
        addToTablesNotToBeCleaned(Arrays.asList(tables));
    }

    /**
     * To be used in an @AfterClass if we need to reset the not-to-clean table filter
     */
    public static void resetTablesNotToBeCleanedFilter() {
        TABLES_NOT_TO_BE_CLEANED.clear();
        TABLES_NOT_TO_BE_CLEANED.addAll(DEFAULT_TABLES_NOT_TO_BE_CLEANED);
    }

    public static void clean(DataSource dataSource) {
        clean(dataSource, "public");
    }

    public static void clean(DataSource dataSource, List<String> schemas) {
        schemas.forEach(schema -> clean(dataSource, schema));
    }

    /**
     * Truncates, in a single statement, the tables of the schema that need it: the ones containing rows
     * and the ones owning a sequence that has been used since the last reset.
     */
    @SneakyThrows
    public static void clean(DataSource dataSource, String schema) {
        inTransaction(dataSource, connection -> {
            List<String> tables = dirtyTables(connection, findTables(connection, schema, SEQUENCE_USED_QUERY));
            if (!tables.isEmpty()) {
                execute(connection, "TRUNCATE %s RESTART IDENTITY CASCADE".formatted(String.join(", ", tables)));
            }
        });
    }

    public static void setTriggers(DataSource dataSource, TriggerStatus status) {
        setTriggers(dataSource, "public", status);
    }

    public static void setTriggers(DataSource dataSource, List<String> schemas, TriggerStatus status) {
        schemas.forEach(schema -> setTriggers(dataSource, schema, status));
    }

    /**
     * Enables or disables all the triggers of the tables of the schema, skipping the tables already in the requested state.
     */
    @SneakyThrows
    public static void setTriggers(DataSource dataSource, String schema, TriggerStatus status) {
        inTransaction(dataSource, connection -> {
            for (Table table : findTables(connection, schema, TRIGGER_TO_TOGGLE_QUERY.formatted(status == TriggerStatus.enable ? "=" : "<>"))) {
                if (table.flagged()) {
                    execute(connection, "ALTER TABLE %s %s TRIGGER ALL".formatted(table.qualifiedName(), status));
                }
            }
        });
    }

    @SneakyThrows
    public static void truncateTable(DataSource dataSource, String tableWithSchema) {
        inTransaction(dataSource, connection -> execute(connection, "TRUNCATE %s RESTART IDENTITY CASCADE".formatted(tableWithSchema)));
    }

    /**
     * Lists the tables of the schema not excluded from cleaning, along with a boolean flag computed by the query.
     * The query takes the schema as parameter and returns the table name and the flag.
     */
    private static List<Table> findTables(Connection connection, String schema, String query) throws SQLException {
        List<Table> tables = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(query)) {
            statement.setString(1, schema);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    String table = resultSet.getString(1);
                    if (TABLES_NOT_TO_BE_CLEANED.stream().noneMatch(table::matches)) {
                        tables.add(new Table(quote(schema) + "." + quote(table), resultSet.getBoolean(2)));
                    }
                }
            }
        }
        return tables;
    }

    /**
     * Returns the tables containing rows, checked in a single query, or flagged as having a used sequence.
     */
    private static List<String> dirtyTables(Connection connection, List<Table> tables) throws SQLException {
        List<String> dirtyTables = new ArrayList<>();
        List<String> existenceChecks = new ArrayList<>();
        for (int i = 0; i < tables.size(); i++) {
            Table table = tables.get(i);
            if (!table.flagged()) {
                existenceChecks.add("SELECT %d WHERE EXISTS (SELECT 1 FROM %s)".formatted(i, table.qualifiedName()));
            }
        }
        boolean[] notEmpty = new boolean[tables.size()];
        if (!existenceChecks.isEmpty()) {
            try (Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery(String.join(" UNION ALL ", existenceChecks))) { // NOSONAR identifiers come from the database metadata
                while (resultSet.next()) {
                    notEmpty[resultSet.getInt(1)] = true;
                }
            }
        }
        for (int i = 0; i < tables.size(); i++) {
            if (tables.get(i).flagged() || notEmpty[i]) {
                dirtyTables.add(tables.get(i).qualifiedName());
            }
        }
        return dirtyTables;
    }

    private static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    private record Table(String qualifiedName, boolean flagged) {}

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql); // NOSONAR identifiers come from the feature files or the database metadata
        }
    }

    /**
     * Runs the action in a transaction committed at the end, whatever the autocommit default of the DataSource.
     */
    static void inTransaction(DataSource dataSource, SqlAction action) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                action.accept(connection);
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(autoCommit);
            }
        }
    }

    @FunctionalInterface
    interface SqlAction {
        void accept(Connection connection) throws SQLException;
    }

    @SuppressWarnings("java:S115")
    public enum TriggerStatus {disable, enable}
}

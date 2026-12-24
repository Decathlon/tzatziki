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

    private static final String TABLES_QUERY = """
            SELECT c.relname
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = ? AND c.relkind IN ('r', 'p')
            """;

    /**
     * Lists the serial/identity sequences owned by the given tables or by their inheritance children or partitions,
     * wherever they live. OFFSET 0 prevents PostgreSQL from probing other relations, possibly not readable, before
     * filtering them out.
     */
    private static final String OWNED_SEQUENCES_CTE = """
            WITH RECURSIVE tree(root, relid) AS (
              SELECT t::oid, t::oid FROM unnest(?::text[]::regclass[]) t
              UNION
              SELECT tree.root, i.inhrelid FROM tree JOIN pg_inherits i ON i.inhparent = tree.relid
            ), owned AS (
              SELECT tree.root, s.seqrelid, s.seqstart, s.seqcache
              FROM tree
              JOIN pg_depend d ON d.refobjid = tree.relid
              JOIN pg_sequence s ON s.seqrelid = d.objid
              WHERE d.classid = 'pg_class'::regclass AND d.refclassid = 'pg_class'::regclass AND d.deptype IN ('a', 'i')
              OFFSET 0
            )
            """;

    /**
     * Keeps the given tables that need cleaning: those having rows (including the rows of their children) or a
     * sequence not at its start value. Row-level security can hide rows, so the tables using it are always kept.
     */
    private static final String DIRTY_TABLES_QUERY = OWNED_SEQUENCES_CTE + """
            SELECT format('%I.%I', nspname, relname)
            FROM (
              SELECT c.oid, n.nspname, c.relname, c.relrowsecurity
              FROM pg_class c
              JOIN pg_namespace n ON n.oid = c.relnamespace
              WHERE c.oid IN (SELECT root FROM tree)
              OFFSET 0
            ) t
            WHERE relrowsecurity
              OR query_to_xml(format('SELECT 1 FROM %s LIMIT 1', oid::regclass), false, true, '')::text <> ''
              OR oid IN (
                SELECT root FROM owned
                WHERE query_to_xml(format('SELECT 1 FROM %s WHERE is_called OR last_value <> %s',
                    seqrelid::regclass, seqstart), false, true, '')::text <> ''
              )
            """;

    /**
     * Restarts the sequences of the given tables and returns the ones left to restart with ALTER SEQUENCE: setval is
     * faster but does not discard the values cached by the other sessions.
     */
    private static final String RESTART_SEQUENCES_QUERY = OWNED_SEQUENCES_CTE + """
            SELECT CASE WHEN seqcache > 1 THEN seqrelid::regclass::text END,
                   CASE WHEN seqcache = 1 THEN setval(seqrelid::regclass, seqstart, false) END
            FROM (SELECT DISTINCT seqrelid, seqstart, seqcache FROM owned) s
            """;

    private static CleanStrategy strategy = CleanStrategy.TRUNCATE;

    /**
     * Finds the tables of the schema having at least one trigger to toggle: disabled ones to enable (=), or enabled ones to disable (<>).
     */
    private static final String TRIGGER_TO_TOGGLE_QUERY = """
            SELECT c.relname
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = ? AND c.relkind IN ('r', 'p')
              AND EXISTS (SELECT 1 FROM pg_trigger t WHERE t.tgrelid = c.oid AND t.tgenabled %s 'D')
            """;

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
     * Selects how {@link #clean} empties the tables. Defaults to {@link CleanStrategy#TRUNCATE}.
     */
    public static void setStrategy(CleanStrategy cleanStrategy) {
        strategy = cleanStrategy;
    }

    /**
     * Empties the tables of the schema that need it (the ones having rows or a sequence used since the last reset)
     * and restarts their sequences, using the current {@link CleanStrategy}.
     */
    @SneakyThrows
    public static void clean(DataSource dataSource, String schema) {
        inTransaction(dataSource, connection -> {
            List<String> tables = selectForTables(connection, DIRTY_TABLES_QUERY, findTables(connection, schema, TABLES_QUERY));
            if (tables.isEmpty()) {
                return;
            }
            if (strategy == CleanStrategy.TRUNCATE) {
                execute(connection, "TRUNCATE %s RESTART IDENTITY CASCADE".formatted(String.join(", ", tables)));
            } else {
                deleteAll(connection, tables);
            }
        });
    }

    private static void deleteAll(Connection connection, List<String> tables) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.addBatch("SET LOCAL session_replication_role = replica");
            for (String table : tables) {
                statement.addBatch("DELETE FROM " + table); // NOSONAR identifiers come from the database metadata
            }
            statement.executeBatch();
        }
        for (String sequence : selectForTables(connection, RESTART_SEQUENCES_QUERY, tables)) {
            execute(connection, "ALTER SEQUENCE %s RESTART".formatted(sequence));
        }
    }

    /**
     * Runs the query on the given tables and returns the non-null values of its first column.
     */
    private static List<String> selectForTables(Connection connection, String query, List<String> tables) throws SQLException {
        List<String> values = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(query)) {
            statement.setArray(1, connection.createArrayOf("text", tables.toArray()));
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    String value = resultSet.getString(1);
                    if (value != null) {
                        values.add(value);
                    }
                }
            }
        }
        return values;
    }

    public static void setTriggers(DataSource dataSource, TriggerStatus status) {
        setTriggers(dataSource, "public", status);
    }

    public static void setTriggers(DataSource dataSource, List<String> schemas, TriggerStatus status) {
        toggleTriggers(dataSource, schemas, status);
    }

    /**
     * Enables or disables all the triggers of the tables of the schema, skipping the tables already in the requested state.
     */
    public static void setTriggers(DataSource dataSource, String schema, TriggerStatus status) {
        toggleTriggers(dataSource, List.of(schema), status);
    }

    /**
     * Same as {@link #setTriggers(DataSource, List, TriggerStatus)}.
     *
     * @return the qualified names of the tables whose triggers were toggled, to be given back to {@link #setTriggersOf}
     */
    @SneakyThrows
    public static List<String> toggleTriggers(DataSource dataSource, List<String> schemas, TriggerStatus status) {
        List<String> tables = new ArrayList<>();
        inTransaction(dataSource, connection -> {
            for (String schema : schemas) {
                tables.addAll(findTables(connection, schema, TRIGGER_TO_TOGGLE_QUERY.formatted(status == TriggerStatus.enable ? "=" : "<>")));
            }
            setTriggersOf(connection, tables, status);
        });
        return tables;
    }

    /**
     * Enables or disables all the triggers of the given tables, without looking for the ones needing it.
     */
    @SneakyThrows
    public static void setTriggersOf(DataSource dataSource, List<String> tables, TriggerStatus status) {
        if (!tables.isEmpty()) {
            inTransaction(dataSource, connection -> setTriggersOf(connection, tables, status));
        }
    }

    private static void setTriggersOf(Connection connection, List<String> tables, TriggerStatus status) throws SQLException {
        if (tables.isEmpty()) {
            return;
        }
        try (Statement statement = connection.createStatement()) {
            for (String table : tables) {
                statement.addBatch("ALTER TABLE %s %s TRIGGER ALL".formatted(table, status)); // NOSONAR identifiers come from the database metadata
            }
            statement.executeBatch();
        }
    }

    @SneakyThrows
    public static void truncateTable(DataSource dataSource, String tableWithSchema) {
        inTransaction(dataSource, connection -> execute(connection, "TRUNCATE %s RESTART IDENTITY CASCADE".formatted(tableWithSchema)));
    }

    /**
     * Lists the qualified names of the tables of the schema matching the query and not excluded from cleaning.
     */
    private static List<String> findTables(Connection connection, String schema, String query) throws SQLException {
        List<String> tables = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(query)) {
            statement.setString(1, schema);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    String table = resultSet.getString(1);
                    if (TABLES_NOT_TO_BE_CLEANED.stream().noneMatch(table::matches)) {
                        tables.add(quote(schema) + "." + quote(table));
                    }
                }
            }
        }
        return tables;
    }

    private static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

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

    /**
     * How {@link #clean} empties the tables.
     */
    public enum CleanStrategy {
        /**
         * {@code TRUNCATE ... RESTART IDENTITY CASCADE}: also empties the tables referencing the cleaned ones, even
         * when they are excluded or in another schema.
         */
        TRUNCATE,
        /**
         * {@code DELETE} with {@code session_replication_role = replica} (requires superuser, like trigger toggling),
         * so neither regular triggers nor foreign keys are fired, then restarts the sequences. Much faster on small tables
         * since TRUNCATE recreates the files of every table, but the tables referencing the cleaned ones are not
         * emptied unless they are cleaned too. {@code ENABLE ALWAYS} and {@code ENABLE REPLICA} triggers are still
         * fired: use {@link #TRUNCATE} if the schema has some on DELETE.
         */
        DELETE
    }

    @SuppressWarnings("java:S115")
    public enum TriggerStatus {disable, enable}
}

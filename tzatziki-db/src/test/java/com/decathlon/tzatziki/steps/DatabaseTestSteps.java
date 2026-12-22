package com.decathlon.tzatziki.steps;

import com.decathlon.tzatziki.utils.DatabaseCleaner;
import io.cucumber.java.After;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import lombok.SneakyThrows;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class DatabaseTestSteps {

    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine").waitingFor(Wait.forListeningPort());
    private static DataSource dataSource;

    static {
        postgres.start();
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(postgres.getJdbcUrl());
        ds.setUser(postgres.getUsername());
        ds.setPassword(postgres.getPassword());
        dataSource = ds;
        DatabaseSteps.registerDataSource(dataSource);
        DatabaseSteps.schemasToClean = List.of("public", "inventory");

        createSchema();
    }

    @SneakyThrows
    private static void createSchema() {
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement()) {
            // Basic test table for cleaner tests
            stmt.execute("CREATE TABLE IF NOT EXISTS test_table (id SERIAL PRIMARY KEY, name VARCHAR(255))");

            // Products table for table-level step tests
            stmt.execute("CREATE TABLE IF NOT EXISTS products (id INTEGER PRIMARY KEY, name VARCHAR(255), price NUMERIC(10,2))");

            // Audit log table for trigger tests
            stmt.execute("CREATE TABLE IF NOT EXISTS audit_log (id SERIAL PRIMARY KEY, table_name VARCHAR(255), operation VARCHAR(50))");

            // Triggered table with an INSERT trigger that writes to audit_log
            stmt.execute("CREATE TABLE IF NOT EXISTS triggered_table (id INTEGER PRIMARY KEY, name VARCHAR(255))");
            stmt.execute("""
                CREATE OR REPLACE FUNCTION log_insert() RETURNS TRIGGER AS $$
                BEGIN
                    INSERT INTO audit_log (table_name, operation) VALUES (TG_TABLE_NAME, TG_OP);
                    RETURN NEW;
                END;
                $$ LANGUAGE plpgsql;
            """);
            stmt.execute("""
                CREATE OR REPLACE TRIGGER triggered_table_insert_trigger
                AFTER INSERT ON triggered_table
                FOR EACH ROW EXECUTE FUNCTION log_insert();
            """);

            // Table in a non-default schema, to check column type resolution for schema-qualified names
            stmt.execute("CREATE SCHEMA IF NOT EXISTS inventory");
            stmt.execute("CREATE TABLE IF NOT EXISTS inventory.stocks (id INTEGER PRIMARY KEY, quantity INTEGER, available BOOLEAN, updated_on DATE, updated_at TIMESTAMPTZ)");

            // Partitioned table whose partition lives in another schema
            stmt.execute("CREATE TABLE IF NOT EXISTS events (id INTEGER, kind VARCHAR(10)) PARTITION BY LIST (kind)");
            stmt.execute("CREATE TABLE IF NOT EXISTS inventory.events_a PARTITION OF events FOR VALUES IN ('a')");

            // Referenced table with a DELETE trigger, for the DELETE cleaning strategy
            stmt.execute("CREATE TABLE IF NOT EXISTS owners (id SERIAL PRIMARY KEY)");
            stmt.execute("CREATE TABLE IF NOT EXISTS pets (id SERIAL PRIMARY KEY, owner_id INTEGER NOT NULL REFERENCES owners(id))");
            stmt.execute("""
                CREATE OR REPLACE FUNCTION log_delete() RETURNS TRIGGER AS $$
                BEGIN
                    INSERT INTO audit_log (table_name, operation) VALUES (TG_TABLE_NAME, TG_OP);
                    RETURN OLD;
                END;
                $$ LANGUAGE plpgsql;
            """);
            stmt.execute("""
                CREATE OR REPLACE TRIGGER owners_delete_trigger
                AFTER DELETE ON owners
                FOR EACH ROW EXECUTE FUNCTION log_delete();
            """);

            // Parent table whose child, in another schema, has its own sequence
            stmt.execute("CREATE TABLE IF NOT EXISTS documents (name VARCHAR(255))");
            stmt.execute("CREATE TABLE IF NOT EXISTS inventory.invoices (id SERIAL) INHERITS (documents)");

            // Table whose sequence values are cached by each session
            stmt.execute("CREATE TABLE IF NOT EXISTS cached_ids (id SERIAL PRIMARY KEY)");
            stmt.execute("ALTER SEQUENCE cached_ids_id_seq CACHE 10");

            // Schema cleaned by a non-superuser: an excluded table it cannot read, and a table whose rows are hidden from it
            stmt.execute("CREATE ROLE restricted_user");
            stmt.execute("CREATE SCHEMA restricted");
            stmt.execute("GRANT USAGE ON SCHEMA restricted TO restricted_user");
            stmt.execute("CREATE TABLE restricted.flyway_schema_history (id SERIAL)");
            stmt.execute("CREATE TABLE restricted.hidden_rows (id INTEGER)");
            stmt.execute("ALTER TABLE restricted.hidden_rows OWNER TO restricted_user");
            stmt.execute("CREATE TABLE restricted.visible_rows (id INTEGER)");
            stmt.execute("ALTER TABLE restricted.visible_rows OWNER TO restricted_user");
            stmt.execute("ALTER TABLE restricted.hidden_rows ENABLE ROW LEVEL SECURITY, FORCE ROW LEVEL SECURITY");

            // Tables whose names require quoting
            stmt.execute("CREATE TABLE IF NOT EXISTS \"audit-events\" (id SERIAL PRIMARY KEY)");
            stmt.execute("CREATE TABLE IF NOT EXISTS \"MixedCase\" (id SERIAL PRIMARY KEY)");
        }
    }

    @Given("^the cleaner uses the (TRUNCATE|DELETE) strategy$")
    public void the_cleaner_uses_the_strategy(DatabaseCleaner.CleanStrategy strategy) {
        DatabaseCleaner.setStrategy(strategy);
    }

    @After
    public void resetCleanStrategy() {
        DatabaseCleaner.setStrategy(DatabaseCleaner.CleanStrategy.TRUNCATE);
    }

    @SneakyThrows
    @Then("after cleaning an owner with a pet, both tables are empty without firing the delete trigger")
    public void cleaning_does_not_fire_triggers_nor_foreign_keys() {
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement()) {
            stmt.execute("INSERT INTO owners (id) VALUES (1)");
            stmt.execute("INSERT INTO pets (owner_id) VALUES (1)");
        }
        DatabaseCleaner.clean(dataSource, "public");
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT (SELECT count(*) FROM owners) + (SELECT count(*) FROM pets) + (SELECT count(*) FROM audit_log)")) {
            rs.next();
            assertThat(rs.getInt(1)).isZero();
        }
    }

    @SneakyThrows
    @Given("the test table has data")
    public void the_test_table_has_data() {
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement()) {
            stmt.execute("INSERT INTO test_table (name) VALUES ('test1'), ('test2')");
        }
    }

    @SneakyThrows
    @Then("after cleaning the test table is empty")
    public void after_cleaning_the_test_table_is_empty() {
        DatabaseCleaner.clean(dataSource, "public");
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT count(*) FROM test_table")) {
            rs.next();
            assertThat(rs.getInt(1)).isZero();
        }
    }

    @SneakyThrows
    @Then("after deleting its rows and cleaning, the next test table id is 1")
    public void the_identity_of_an_emptied_table_is_restarted() {
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement()) {
            stmt.execute("DELETE FROM test_table");
        }
        DatabaseCleaner.clean(dataSource, "public");
        assertThat(nextTestTableId()).isEqualTo(1);
    }

    @SneakyThrows
    @Then("after moving the test table sequence and cleaning, the next test table id is 1")
    public void a_sequence_moved_without_being_called_is_restarted() {
        DatabaseCleaner.clean(dataSource, "public");
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement()) {
            stmt.execute("SELECT setval('test_table_id_seq', 42, false)");
        }
        DatabaseCleaner.clean(dataSource, "public");
        assertThat(nextTestTableId()).isEqualTo(1);
    }

    @SneakyThrows
    @Then("after cleaning the public schema, the partition of the events table in the inventory schema is empty")
    public void the_children_of_a_parent_in_another_schema_are_cleaned() {
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement()) {
            stmt.execute("INSERT INTO events (id, kind) VALUES (1, 'a')");
        }
        DatabaseCleaner.clean(dataSource, "public");
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT count(*) FROM inventory.events_a")) {
            rs.next();
            assertThat(rs.getInt(1)).isZero();
        }
    }

    @SneakyThrows
    @Then("after cleaning the public schema, the sequence of a child table in the inventory schema is restarted")
    public void the_sequences_of_the_children_are_restarted() {
        try (Connection connection = dataSource.getConnection()) {
            String insert = "INSERT INTO inventory.invoices (name) VALUES ('test') RETURNING id";
            queryInt(connection, insert);
            DatabaseCleaner.clean(dataSource, "public");
            assertThat(queryInt(connection, insert)).isEqualTo(1);

            // the child is already empty: only its sequence needs cleaning
            try (Statement stmt = connection.createStatement()) {
                stmt.execute("DELETE FROM inventory.invoices");
            }
            DatabaseCleaner.clean(dataSource, "public");
            assertThat(queryInt(connection, insert)).isEqualTo(1);
        }
    }

    @SneakyThrows
    @Then("after cleaning, a connection opened before does not use its cached sequence values")
    public void the_cached_sequence_values_are_discarded() {
        try (Connection connection = dataSource.getConnection()) {
            String insert = "INSERT INTO cached_ids DEFAULT VALUES RETURNING id";
            queryInt(connection, insert);
            DatabaseCleaner.clean(dataSource, "public");
            assertThat(queryInt(connection, insert)).isEqualTo(1);
        }
    }

    @SneakyThrows
    @Then("^a non-superuser can clean the (visible|hidden)_rows table next to an excluded table it cannot read$")
    public void a_non_superuser_can_clean(String visibility) {
        String table = "restricted." + visibility + "_rows";
        PGSimpleDataSource restricted = new PGSimpleDataSource();
        restricted.setUrl(postgres.getJdbcUrl());
        restricted.setUser(postgres.getUsername());
        restricted.setPassword(postgres.getPassword());
        restricted.setOptions("-c role=restricted_user");
        try (Connection connection = dataSource.getConnection()) {
            try (Statement stmt = connection.createStatement()) {
                stmt.execute("INSERT INTO " + table + " VALUES (1)");
            }
            DatabaseCleaner.clean(restricted, "restricted");
            assertThat(queryInt(connection, "SELECT count(*) FROM " + table)).isZero();
        }
    }

    @SneakyThrows
    private int nextTestTableId() {
        try (Connection connection = dataSource.getConnection()) {
            return queryInt(connection, "INSERT INTO test_table (name) VALUES ('test') RETURNING id");
        }
    }

    @SneakyThrows
    private static int queryInt(Connection connection, String sql) {
        try (Statement stmt = connection.createStatement(); ResultSet rs = stmt.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    @SneakyThrows
    @Given("^the \"([^\"]+)\" table has a row$")
    public void the_quoted_table_has_a_row(String table) {
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement()) {
            stmt.execute("INSERT INTO \"%s\" DEFAULT VALUES".formatted(table));
        }
    }

    @SneakyThrows
    @Then("^after cleaning the \"([^\"]+)\" table is empty$")
    public void after_cleaning_the_quoted_table_is_empty(String table) {
        DatabaseCleaner.clean(dataSource, "public");
        DatabaseCleaner.setTriggers(dataSource, "public", DatabaseCleaner.TriggerStatus.enable);
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT count(*) FROM \"%s\"".formatted(table))) {
            rs.next();
            assertThat(rs.getInt(1)).isZero();
        }
    }

    @SneakyThrows
    @Then("^tables excluded from cleaning keep their data until the filter is reset$")
    public void excluded_tables_keep_their_data() {
        DatabaseCleaner.addToTablesNotToBeCleaned("test_table");
        try {
            DatabaseCleaner.clean(dataSource);
            assertThat(countTestTable()).isEqualTo(2);
        } finally {
            DatabaseCleaner.resetTablesNotToBeCleanedFilter();
        }
        DatabaseCleaner.clean(dataSource, List.of("public"));
        assertThat(countTestTable()).isZero();
    }

    @SneakyThrows
    @Then("^triggers of the default schema can be toggled$")
    public void triggers_of_the_default_schema_can_be_toggled() {
        DatabaseCleaner.setTriggers(dataSource, DatabaseCleaner.TriggerStatus.disable);
        assertThat(triggeredTableTriggerStatus()).isEqualTo("D");
        DatabaseCleaner.setTriggers(dataSource, DatabaseCleaner.TriggerStatus.enable);
        assertThat(triggeredTableTriggerStatus()).isEqualTo("O");
    }

    @SneakyThrows
    private String triggeredTableTriggerStatus() {
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT tgenabled FROM pg_trigger WHERE tgrelid = 'triggered_table'::regclass AND NOT tgisinternal")) {
            assertThat(rs.next()).isTrue();
            return rs.getString("tgenabled");
        }
    }

    @SneakyThrows
    private int countTestTable() {
        try (Connection connection = dataSource.getConnection();
             Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT count(*) FROM test_table")) {
            rs.next();
            return rs.getInt(1);
        }
    }
}

package com.decathlon.tzatziki.spring.jpa.parallel;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LaneDatabasesTest {

    @ParameterizedTest
    @ValueSource(strings = {"jdbc:postgresql://localhost:5432/test?a=b", "jdbc:p6spy:postgresql://localhost:5432/test"})
    void supports_the_postgresql_urls_even_wrapped_by_another_driver(String url) {
        assertThatCode(() -> new LaneDatabases("dataSource", dataSource(url))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"jdbc:h2:mem:test", "jdbc:mysql://localhost/postgresql"})
    void rejects_the_other_databases(String url) {
        assertThatThrownBy(() -> new LaneDatabases("dataSource", dataSource(url))).isInstanceOf(IllegalStateException.class);
    }

    private static HikariDataSource dataSource(String url) {
        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setJdbcUrl(url);
        return dataSource;
    }
}

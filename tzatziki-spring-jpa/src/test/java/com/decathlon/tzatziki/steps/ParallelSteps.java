package com.decathlon.tzatziki.steps;

import com.decathlon.tzatziki.utils.Asserts;
import com.decathlon.tzatziki.utils.HttpUtils;
import com.decathlon.tzatziki.utils.Lane;
import com.zaxxer.hikari.HikariDataSource;
import io.cucumber.java.After;
import io.cucumber.java.AfterAll;
import io.cucumber.java.Before;
import io.cucumber.java.en.Then;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.web.client.RestTemplate;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

public class ParallelSteps {

    private static final AtomicInteger RUNNING = new AtomicInteger();
    private static final AtomicInteger MAX_RUNNING = new AtomicInteger();

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ConfigurableListableBeanFactory beanFactory;

    @Before
    public void before() {
        MAX_RUNNING.accumulateAndGet(RUNNING.incrementAndGet(), Math::max);
    }

    @After
    public void after() {
        RUNNING.decrementAndGet();
    }

    @AfterAll
    public static void the_scenarios_have_really_been_executed_in_parallel() {
        assertThat(MAX_RUNNING).hasValue(Lane.count());
    }

    @Then("only {int} orders of {string} at {int} are saved")
    public void only_the_orders_are_saved(int count, String buyer, int price) {
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        Asserts.awaitUntilAsserted(() -> {
            assertThat(jdbcTemplate.queryForObject("select count(*) from orders", Integer.class)).isEqualTo(count);
            assertThat(jdbcTemplate.queryForObject("select count(*) from orders where buyer = ? and price = ?", Integer.class, buyer, price)).isEqualTo(count);
        });
    }

    @Then("a datasource routing to another pool of the same database finds {string} in the users table")
    public void a_routing_datasource_is_isolated(String firstName) throws SQLException {
        HikariDataSource replica = new HikariDataSource();
        dataSource.unwrap(HikariDataSource.class).copyStateTo(replica);
        replica.setJdbcUrl(replica.getJdbcUrl() + "&ApplicationName=replica");

        assertThatThrownBy(() -> routingTo(replica)).hasMessageContaining("its target 'replica' has to be a bean");
        DataSource routing = routingTo((DataSource) beanFactory.applyBeanPostProcessorsAfterInitialization(replica, "replica"));
        JdbcTemplate jdbcTemplate = new JdbcTemplate(routing);
        assertThat(jdbcTemplate.queryForList("select first_name from users", String.class)).containsExactly(firstName);
        assertThat(jdbcTemplate.queryForObject("show application_name", String.class)).isEqualTo("replica");
    }

    private DataSource routingTo(DataSource target) {
        AbstractRoutingDataSource routing = new AbstractRoutingDataSource() {
            @Override
            protected Object determineCurrentLookupKey() {
                return "replica";
            }
        };
        routing.setTargetDataSources(Map.of("replica", target));
        routing.afterPropertiesSet();
        return (DataSource) beanFactory.applyBeanPostProcessorsAfterInitialization(routing, "routing");
    }

    @Then("no other scenario is running")
    public void no_other_scenario_is_running() {
        assertThat(RUNNING).hasValue(1);
    }

    @Then("a thread that belongs to no scenario can access the database and gets {string} from {string}")
    public void a_thread_that_belongs_to_no_scenario_is_accepted(String body, String mockedUrl) throws Exception {
        String[] results = new String[2];
        Thread thread = new Thread(() -> {
            results[0] = new JdbcTemplate(dataSource).queryForObject("select count(*) from users", String.class);
            results[1] = new RestTemplate().getForObject(HttpUtils.target(mockedUrl), String.class);
        });
        thread.start();
        thread.join();
        assertThat(results).containsExactly("1", body);
    }

    @Then("a thread that belongs to no scenario can access neither the database nor {string}")
    public void a_thread_that_belongs_to_no_scenario_is_rejected(String mockedUrl) throws InterruptedException {
        assertThat(failureOf(() -> HttpUtils.target(mockedUrl))).hasMessageContaining("belongs to no scenario");
        assertThat(failureOf(() -> dataSource.getConnection().close())).hasMessageContaining("belongs to no scenario");
    }

    // the lane is propagated by the pools, but not by a thread that is created directly
    private static Throwable failureOf(ThrowingCallable callable) throws InterruptedException {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(() -> failure.set(catchThrowable(callable)));
        thread.start();
        thread.join();
        return failure.get();
    }
}

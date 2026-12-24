package com.decathlon.tzatziki.steps;

import com.decathlon.tzatziki.kafka.CountService;
import com.decathlon.tzatziki.kafka.LaneBrokers;
import com.decathlon.tzatziki.utils.Lane;
import io.cucumber.java.After;
import io.cucumber.java.AfterAll;
import io.cucumber.java.Before;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class ParallelSteps {

    private static final AtomicInteger RUNNING = new AtomicInteger();
    private static final AtomicInteger MAX_RUNNING = new AtomicInteger();

    @Autowired
    private CountService countService;
    @Autowired
    @Qualifier("jsonKafkaTemplate")
    private KafkaTemplate<String, String> jsonKafkaTemplate;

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

    @Then("the messages have been received in the lane of this scenario")
    public void the_messages_have_been_received_in_the_lane_of_this_scenario() {
        assertThat(countService.lastLane()).isEqualTo(Lane.current());
    }

    @Given("{word} leaves more unread messages on the {word} topic than a single poll can return")
    public void leaves_more_unread_messages_than_a_single_poll_can_return(String name, String topic) {
        // a fetch returns up to 1MB per partition
        String message = "{\"id\": 2, \"name\": \"%s\", \"padding\": \"%s\"}".formatted(name, "x".repeat(600_000));
        jsonKafkaTemplate.send(topic, message).join();
        jsonKafkaTemplate.send(topic, message).join();
    }

    @Then("a thread that belongs to no scenario can't send a message on the {word} topic")
    public void a_thread_that_belongs_to_no_scenario_is_rejected(String topic) {
        FutureTask<?> task = new FutureTask<>(() -> jsonKafkaTemplate.send(topic, "{}"));
        new Thread(task).start();
        assertThatThrownBy(task::get).hasMessageContaining("belongs to no scenario");
    }

    @Then("the address of a broker that is already the one of the lane is left untouched")
    public void the_address_of_a_broker_already_routed_is_left_untouched() {
        String broker = LaneBrokers.of(SpringKafkaSteps.bootstrapServers());
        assertThat(LaneBrokers.of(broker)).isEqualTo(broker);
    }
}

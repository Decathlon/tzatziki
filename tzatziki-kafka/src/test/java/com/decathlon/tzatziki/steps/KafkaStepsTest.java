package com.decathlon.tzatziki.steps;

import com.decathlon.tzatziki.kafka.PlainKafkaBackend;
import com.decathlon.tzatziki.utils.Comparison;
import com.decathlon.tzatziki.utils.Guard;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KafkaStepsTest {

    private static final TopicPartition PARTITION = new TopicPartition("users", 0);
    private static final String BOTH_USERS = """
            - id: 1
            - id: 2
            """;

    private final MockConsumer<String, String> consumer = new MockConsumer<>("earliest");
    private final KafkaSteps steps = new KafkaSteps(new ObjectSteps());

    @BeforeEach
    void before() {
        consumer.updatePartitions("users", List.of(new PartitionInfo("users", 0, null, null, null)));
        consumer.updateBeginningOffsets(Map.of(PARTITION, 0L));
        consumer.updateEndOffsets(Map.of(PARTITION, 0L));
        consumer.assign(List.of(PARTITION));
        KafkaSteps.setBackend(new PlainKafkaBackend() {
            @Override
            public synchronized Consumer<String, String> getJsonConsumer(String topic) {
                return consumer;
            }
        });
    }

    @AfterEach
    void after() {
        KafkaSteps.setBackend(null);
    }

    @Test
    void messages_returned_by_several_polls_are_asserted_together() {
        consumer.schedulePollTask(() -> publish(1));
        consumer.schedulePollTask(() -> publish(2));

        assertThatCode(this::assertBothUsers).doesNotThrowAnyException();
    }

    @Test
    void messages_returned_by_several_polls_are_counted_together() {
        consumer.schedulePollTask(() -> publish(1));
        consumer.schedulePollTask(() -> publish(2));

        assertThatCode(() -> assertCount(2)).doesNotThrowAnyException();
    }

    @Test
    void messages_of_a_failed_attempt_are_seen_by_the_next_one() {
        publish(1);
        assertThatThrownBy(this::assertBothUsers).isInstanceOf(AssertionError.class);

        // unlike a broker, the MockConsumer forgets what it returned
        publish(1);
        publish(2);
        assertThatCode(this::assertBothUsers).doesNotThrowAnyException();
    }

    @Test
    void a_message_already_on_the_topic_is_not_missed_when_the_broker_is_slow() {
        consumer.updateEndOffsets(Map.of(PARTITION, 1L));
        consumer.schedulePollTask(() -> {
            // nothing returned in time
        });
        consumer.schedulePollTask(() -> publish(1));

        assertThatThrownBy(() -> assertCount(0)).isInstanceOf(AssertionError.class);
    }

    private void publish(int id) {
        consumer.addRecord(new ConsumerRecord<>("users", 0, id - 1L, null, "{\"id\": %d}".formatted(id)));
    }

    private void assertBothUsers() {
        steps.the_topic_contains(Guard.always(), false, "users", Comparison.CONTAINS_ONLY, "json messages", BOTH_USERS);
    }

    private void assertCount(int amount) {
        steps.the_topic_contains_n_messages(Guard.always(), "users", amount, "json messages");
    }
}

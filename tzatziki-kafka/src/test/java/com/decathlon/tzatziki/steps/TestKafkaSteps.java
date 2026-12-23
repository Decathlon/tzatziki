package com.decathlon.tzatziki.steps;

import com.decathlon.tzatziki.kafka.KafkaConfigurationProperties;
import com.decathlon.tzatziki.utils.Lane;
import io.cucumber.java.BeforeAll;
import org.testcontainers.kafka.KafkaContainer;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Test lifecycle setup for tzatziki-kafka module tests.
 * Starts a TestContainers Kafka broker and configures system properties.
 */
public class TestKafkaSteps {

    private static final List<KafkaContainer> KAFKAS = IntStream.range(0, Boolean.getBoolean("shared-broker") ? 1 : Lane.count())
            .mapToObj(lane -> new KafkaContainer("apache/kafka-native:3.8.0"))
            .toList();

    @BeforeAll
    public static void beforeAll() {
        KAFKAS.stream().filter(kafka -> !kafka.isRunning()).forEach(KafkaContainer::start);
        System.setProperty(KafkaConfigurationProperties.BOOTSTRAP_SERVERS, KAFKAS.get(0).getBootstrapServers());
        if (KAFKAS.size() > 1) {
            System.setProperty(KafkaConfigurationProperties.LANES_BOOTSTRAP_SERVERS, KAFKAS.stream()
                    .map(KafkaContainer::getBootstrapServers)
                    .collect(Collectors.joining(";")));
        }
        KafkaSteps.autoSeekTopics("json-output", "offset-mgr-topic", "shared-topic");
    }
}

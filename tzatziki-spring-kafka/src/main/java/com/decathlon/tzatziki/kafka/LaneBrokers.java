package com.decathlon.tzatziki.kafka;

import com.decathlon.tzatziki.utils.Lane;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/**
 * The broker of each {@link Lane}: the topics, the offsets and the consumer groups keep their names but are isolated.
 * The first lane uses the broker of the application, the other ones an embedded broker started on demand.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LaneBrokers {

    private static final Map<String, List<String>> LANES_BY_ORIGINAL = new HashMap<>();
    private static Map<String, String> brokerProperties = Map.of();

    public static synchronized void setBrokerProperties(Map<String, String> properties) {
        brokerProperties = Map.copyOf(properties);
    }

    /**
     * @param original the bootstrap servers configured by the application
     * @return the ones to use for the current lane
     */
    public static synchronized String of(String original) {
        if (!Lane.isBound()) {
            return original;
        }
        List<String> lanes = LANES_BY_ORIGINAL.get(original);
        if (lanes == null) {
            lanes = start(original);
            LANES_BY_ORIGINAL.put(original, lanes);
        }
        return lanes.get(Lane.current() - 1);
    }

    private static List<String> start(String original) {
        List<String> configured = KafkaConfigurationProperties.getLanesBootstrapServers();
        if (!configured.isEmpty()) {
            return configured;
        }
        String embeddedBrokers = System.getProperty(EmbeddedKafkaBroker.SPRING_EMBEDDED_KAFKA_BROKERS);
        List<String> lanes = new ArrayList<>();
        lanes.add(original);
        for (int lane = 2; lane <= Lane.count(); lane++) {
            EmbeddedKafkaBroker broker = new EmbeddedKafkaKraftBroker(1, 1)
                    .brokerProperties(brokerProperties)
                    .brokerListProperty("tzatziki.parallel.kafka.lane-" + lane);
            broker.afterPropertiesSet();
            lanes.add(broker.getBrokersAsString());
        }
        // each broker replaces the property when it starts, but the application has to keep using the original one
        if (embeddedBrokers == null) {
            System.clearProperty(EmbeddedKafkaBroker.SPRING_EMBEDDED_KAFKA_BROKERS);
        } else {
            System.setProperty(EmbeddedKafkaBroker.SPRING_EMBEDDED_KAFKA_BROKERS, embeddedBrokers);
        }
        return lanes;
    }

    static String bootstrapServersOf(Map<String, Object> properties) {
        Object bootstrapServers = properties.get("bootstrap.servers");
        return bootstrapServers instanceof Iterable<?> servers
                ? StreamSupport.stream(servers.spliterator(), false).map(String::valueOf).collect(Collectors.joining(","))
                : String.valueOf(bootstrapServers);
    }

    static IllegalStateException noScenario(String action) {
        return new IllegalStateException("%s from the thread '%s' which belongs to no scenario: it can't be routed to the right broker. Propagate the lane with Lane.wrap(...) or run this scenario alone with @isolated"
                .formatted(action, Thread.currentThread().getName()));
    }
}

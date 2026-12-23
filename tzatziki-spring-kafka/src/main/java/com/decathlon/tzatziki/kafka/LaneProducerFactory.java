package com.decathlon.tzatziki.kafka;

import com.decathlon.tzatziki.utils.Lane;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.core.ProducerPostProcessor;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Creates the producers with a copy of the original factory connected to the broker of the current lane.
 */
class LaneProducerFactory<K, V> extends DefaultKafkaProducerFactory<K, V> {

    private final DefaultKafkaProducerFactory<K, V> original;
    private final String bootstrapServers;
    private final Map<Integer, DefaultKafkaProducerFactory<K, V>> lanes = new ConcurrentHashMap<>();

    LaneProducerFactory(DefaultKafkaProducerFactory<K, V> original) {
        super(original.getConfigurationProperties());
        this.original = original;
        this.bootstrapServers = LaneBrokers.bootstrapServersOf(original.getConfigurationProperties());
    }

    private DefaultKafkaProducerFactory<K, V> current() {
        if (Lane.isBound()) {
            return lanes.computeIfAbsent(Lane.current(), lane ->
                    (DefaultKafkaProducerFactory<K, V>) original.copyWithConfigurationOverride(
                            Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, LaneBrokers.of(bootstrapServers))));
        }
        if (!lanes.isEmpty()) {
            throw LaneBrokers.noScenario("a Kafka message was sent");
        }
        return original;
    }

    @Override
    public Producer<K, V> createProducer() {
        return current().createProducer();
    }

    @Override
    public Producer<K, V> createProducer(String transactionIdPrefix) {
        return current().createProducer(transactionIdPrefix);
    }

    @Override
    public Producer<K, V> createNonTransactionalProducer() {
        return current().createNonTransactionalProducer();
    }

    @Override
    public ProducerFactory<K, V> copyWithConfigurationOverride(Map<String, Object> overrideProperties) {
        return new LaneProducerFactory<>((DefaultKafkaProducerFactory<K, V>) original.copyWithConfigurationOverride(overrideProperties));
    }

    @Override
    public boolean transactionCapable() {
        return original.transactionCapable();
    }

    @Override
    public String getTransactionIdPrefix() {
        return original.getTransactionIdPrefix();
    }

    @Override
    public boolean isProducerPerThread() {
        return original.isProducerPerThread();
    }

    @Override
    public Duration getPhysicalCloseTimeout() {
        return original.getPhysicalCloseTimeout();
    }

    @Override
    public void addListener(Listener<K, V> listener) {
        original.addListener(listener);
        lanes.values().forEach(lane -> lane.addListener(listener));
    }

    @Override
    public List<Listener<K, V>> getListeners() {
        return original.getListeners();
    }

    @Override
    public void addPostProcessor(ProducerPostProcessor<K, V> postProcessor) {
        original.addPostProcessor(postProcessor);
        lanes.values().forEach(lane -> lane.addPostProcessor(postProcessor));
    }

    @Override
    public List<ProducerPostProcessor<K, V>> getPostProcessors() {
        return original.getPostProcessors();
    }

    @Override
    public void closeThreadBoundProducer() {
        original.closeThreadBoundProducer();
        lanes.values().forEach(DefaultKafkaProducerFactory::closeThreadBoundProducer);
    }

    @Override
    public void reset() {
        original.reset();
        lanes.values().forEach(DefaultKafkaProducerFactory::reset);
    }

    @Override
    public void destroy() {
        original.destroy();
        lanes.values().forEach(DefaultKafkaProducerFactory::destroy);
    }
}

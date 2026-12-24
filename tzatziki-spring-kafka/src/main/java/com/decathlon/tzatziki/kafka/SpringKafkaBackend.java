package com.decathlon.tzatziki.kafka;

import com.decathlon.tzatziki.utils.Lane;
import com.decathlon.tzatziki.utils.LaneLocal;
import com.decathlon.tzatziki.utils.Methods;
import lombok.extern.slf4j.Slf4j;
import org.apache.avro.generic.GenericRecord;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.decathlon.tzatziki.utils.Asserts.awaitUntil;

/**
 * Spring Kafka implementation of {@link KafkaBackend}.
 * Uses {@link KafkaTemplate} for producing and {@link ConsumerFactory} for consuming.
 * Delegates offset management to {@link KafkaInterceptor} (AOP-based proxy).
 */
@Slf4j
public class SpringKafkaBackend implements KafkaBackend {

    private static final LaneLocal<Map<String, List<Consumer<Object, Object>>>> avroJacksonConsumers = new LaneLocal<>(ConcurrentHashMap::new);
    private static final LaneLocal<Map<String, Consumer<?, GenericRecord>>> avroConsumers = new LaneLocal<>(ConcurrentHashMap::new);
    private static final LaneLocal<Map<String, Consumer<String, String>>> jsonConsumers = new LaneLocal<>(ConcurrentHashMap::new);

    private final KafkaTemplate<GenericRecord, GenericRecord> avroKeyMessageKafkaTemplate;
    private final KafkaTemplate<String, GenericRecord> avroKafkaTemplate;
    private final KafkaTemplate<String, String> jsonKafkaTemplate;
    private final List<ConsumerFactory<Object, Object>> avroJacksonConsumerFactories;
    private final List<ConsumerFactory<String, GenericRecord>> avroConsumerFactories;
    private final List<ConsumerFactory<String, String>> jsonConsumerFactories;
    private final KafkaListenerEndpointRegistry listeners;

    public SpringKafkaBackend(
            KafkaTemplate<GenericRecord, GenericRecord> avroKeyMessageKafkaTemplate,
            KafkaTemplate<String, GenericRecord> avroKafkaTemplate,
            KafkaTemplate<String, String> jsonKafkaTemplate,
            List<ConsumerFactory<Object, Object>> avroJacksonConsumerFactories,
            List<ConsumerFactory<String, GenericRecord>> avroConsumerFactories,
            List<ConsumerFactory<String, String>> jsonConsumerFactories,
            KafkaListenerEndpointRegistry listeners) {
        this.avroKeyMessageKafkaTemplate = avroKeyMessageKafkaTemplate;
        this.avroKafkaTemplate = avroKafkaTemplate;
        this.jsonKafkaTemplate = jsonKafkaTemplate;
        this.avroJacksonConsumerFactories = avroJacksonConsumerFactories;
        this.avroConsumerFactories = avroConsumerFactories;
        this.jsonConsumerFactories = jsonConsumerFactories;
        this.listeners = listeners;
    }

    // ===== Producing =====

    @Override
    public RecordMetadata sendAvro(ProducerRecord<String, GenericRecord> producerRecord) {
        return blockingSend(avroKafkaTemplate, producerRecord).getRecordMetadata();
    }

    @Override
    public RecordMetadata sendAvroKeyMessage(ProducerRecord<GenericRecord, GenericRecord> producerRecord) {
        return blockingSend(avroKeyMessageKafkaTemplate, producerRecord).getRecordMetadata();
    }

    @Override
    public RecordMetadata sendJson(ProducerRecord<String, String> producerRecord) {
        return blockingSend(jsonKafkaTemplate, producerRecord).getRecordMetadata();
    }

    @Override
    public void flushAvroProducer() {
        if (avroKafkaTemplate != null) avroKafkaTemplate.flush();
    }

    @Override
    public void flushAvroKeyMessageProducer() {
        if (avroKeyMessageKafkaTemplate != null) avroKeyMessageKafkaTemplate.flush();
    }

    @Override
    public void flushJsonProducer() {
        if (jsonKafkaTemplate != null) jsonKafkaTemplate.flush();
    }

    // ===== Consuming =====

    @Override
    public Consumer<String, GenericRecord> getAvroConsumer(String topic) {
        if (avroConsumerFactories.isEmpty()) {
            return null;
        }
        return (Consumer<String, GenericRecord>) avroConsumers.get().computeIfAbsent(topic,
                t -> avroConsumerFactories.get(0).createConsumer(UUID.randomUUID() + "_avro_" + t, null, "", withoutFetchDelay()));
    }

    @Override
    public Consumer<String, String> getJsonConsumer(String topic) {
        if (jsonConsumerFactories.isEmpty()) {
            return null;
        }
        return jsonConsumers.get().computeIfAbsent(topic,
                t -> jsonConsumerFactories.get(0).createConsumer(UUID.randomUUID() + "_json_" + t, null, "", withoutFetchDelay()));
    }

    @Override
    public List<Consumer<?, ?>> getAllConsumers(String topic) {
        return Stream.concat(
                getAvroJacksonConsumers(topic).stream(),
                Stream.of(getAvroConsumer(topic), getJsonConsumer(topic))
        ).filter(Objects::nonNull).toList();
    }

    public List<Consumer<Object, Object>> getAvroJacksonConsumers(String topic) {
        if (avroJacksonConsumerFactories == null || avroJacksonConsumerFactories.isEmpty()) {
            return Collections.emptyList();
        }
        return avroJacksonConsumers.get().computeIfAbsent(topic, t -> avroJacksonConsumerFactories.stream()
                .map(factory -> factory.createConsumer(UUID.randomUUID() + "_avro_jackson_" + t, null, "", withoutFetchDelay()))
                .toList());
    }

    // ===== Offset management =====

    @Override
    public void beforeScenario(Set<String> topicsToAutoSeek) {
        KafkaInterceptor.before();
        if (Lane.isParallel()) {
            KafkaInterceptor.offsets().putAll(LaneBrokers.endOffsets());
            // otherwise the first poll would return what the previous scenario of the lane didn't read
            Stream.of(jsonConsumers.get().values(), avroConsumers.get().values(), avroJacksonConsumers.get().values().stream().flatMap(List::stream).toList())
                    .flatMap(Collection::stream)
                    .forEach(Consumer::unsubscribe);
        }
        topicsToAutoSeek.forEach(topic -> getAllConsumers(topic).forEach(consumer -> {
            Map<String, List<PartitionInfo>> partitionsByTopic = consumer.listTopics();
            if (partitionsByTopic.containsKey(topic)) {
                List<TopicPartition> topicPartitions = partitionsByTopic.get(topic).stream()
                        .map(pi -> new TopicPartition(pi.topic(), pi.partition()))
                        .toList();
                if (!consumer.assignment().containsAll(topicPartitions)) {
                    consumer.assign(topicPartitions);
                    consumer.commitSync();
                }
                consumer.seekToEnd(topicPartitions);
                KafkaInterceptor.disable();
                consumer.partitionsFor(topic).stream()
                        .map(pi -> new TopicPartition(topic, pi.partition()))
                        .forEach(topicPartition -> {
                            long position = consumer.position(topicPartition);
                            log.debug("setting offset of {} topic to {}", topicPartition.topic(), position);
                            KafkaInterceptor.offsets().put(topicPartition, position);
                        });
                KafkaInterceptor.enable();
            }
        }));
    }

    @Override
    public long adjustedOffsetFor(TopicPartition tp) {
        return KafkaInterceptor.adjustedOffsetFor(tp);
    }

    @Override
    public long consumerSeekOffset(TopicPartition tp) {
        // The consumer proxy transparently handles offset adjustment,
        // so consumer seek operations use logical offset 0 (start of current test)
        return 0;
    }

    @Override
    public void seekConsumerToTestStart(Consumer<?, ?> consumer, String topic) {
        List<TopicPartition> partitions = consumer.partitionsFor(topic).stream()
                .map(pi -> new TopicPartition(pi.topic(), pi.partition()))
                .toList();
        // The consumer proxy adjusts seekToBeginning to seek to the adjusted offset
        consumer.seekToBeginning(partitions);
    }

    @Override
    public void seekAllToEnd(String topic) {
        getAllConsumers(topic).forEach(consumer -> {
            Map<String, List<PartitionInfo>> partitionsByTopic = consumer.listTopics();
            if (partitionsByTopic.containsKey(topic)) {
                List<TopicPartition> topicPartitions = partitionsByTopic.get(topic).stream()
                        .map(pi -> new TopicPartition(pi.topic(), pi.partition()))
                        .toList();
                if (!consumer.assignment().containsAll(topicPartitions)) {
                    consumer.assign(topicPartitions);
                    consumer.commitSync();
                }
                consumer.seekToEnd(topicPartitions);
                KafkaInterceptor.disable();
                consumer.partitionsFor(topic).stream()
                        .map(pi -> new TopicPartition(topic, pi.partition()))
                        .forEach(tp -> {
                            long position = consumer.position(tp);
                            log.debug("seek-to-end: setting offset of {} to {}", tp, position);
                            KafkaInterceptor.offsets().put(tp, position);
                        });
                KafkaInterceptor.enable();
            }
        });
    }

    // ===== Offset management toggle =====

    @Override
    public void disableOffsetManagement() {
        KafkaInterceptor.disable();
    }

    @Override
    public void enableOffsetManagement() {
        KafkaInterceptor.enable();
    }

    @Override
    public Runnable stopConsumersOf(String groupId) {
        if (listeners == null) {
            return KafkaBackend.super.stopConsumersOf(groupId);
        }
        List<? extends MessageListenerContainer> stopped = listeners.getAllListenerContainers().stream()
                .filter(container -> groupId.equals(container.getGroupId()))
                .flatMap(SpringKafkaBackend::consumersOf)
                .filter(MessageListenerContainer::isRunning)
                .toList();
        CompletableFuture.allOf(stopped.stream()
                .map(container -> CompletableFuture.runAsync(container::stop))
                .toArray(CompletableFuture[]::new)).join();
        return () -> stopped.forEach(MessageListenerContainer::start);
    }

    /**
     * The other lanes are still using their own consumers of the same container.
     */
    private static Stream<? extends MessageListenerContainer> consumersOf(MessageListenerContainer container) {
        if (container instanceof ConcurrentMessageListenerContainer<?, ?> concurrentContainer) {
            List<? extends MessageListenerContainer> consumers = concurrentContainer.getContainers();
            return IntStream.range(0, consumers.size())
                    .filter(index -> !Lane.isParallel() || LaneConsumers.laneOfChildContainer(index) == Lane.current())
                    .mapToObj(consumers::get);
        }
        return Stream.of(container);
    }

    // ===== Admin =====

    @Override
    public Map<String, Object> adminProperties() {
        return getAnyConsumerFactory().getConfigurationProperties();
    }

    private ConsumerFactory<?, ?> getAnyConsumerFactory() {
        return Stream.concat(
                Stream.concat(jsonConsumerFactories.stream(), avroConsumerFactories.stream()),
                avroJacksonConsumerFactories.stream()
        ).findFirst().orElseThrow(() -> new IllegalStateException("No ConsumerFactory available"));
    }

    // ===== "consumed from" lifecycle (Spring-only) =====

    public static void beforePublishForConsumption(boolean successfully) {
        KafkaInterceptor.awaitForSuccessfulOnly(successfully);
    }

    public void afterPublishForConsumption(List<RecordMetadata> results) {
        results.forEach(metadata -> {
            awaitUntil(() -> KafkaInterceptor.isProcessed(metadata.toString()));
            KafkaInterceptor.removeProcessed(metadata.toString());
        });
        log.debug("processed {}", results);
    }

    public static void afterPublishForConsumptionCleanup() {
        KafkaInterceptor.awaitForSuccessfulOnly(false);
    }

    // ===== Private helpers =====

    /**
     * The factories are the ones of the application: when they are tuned to fetch large batches,
     * the broker would hold back the few messages of a scenario until fetch.max.wait.ms.
     */
    private static Properties withoutFetchDelay() {
        Properties properties = new Properties();
        properties.setProperty(ConsumerConfig.FETCH_MIN_BYTES_CONFIG, "1");
        properties.setProperty(ConsumerConfig.FETCH_MAX_WAIT_MS_CONFIG, "10");
        return properties;
    }

    private <K, V> SendResult<K, V> blockingSend(KafkaTemplate<K, V> kafkaTemplate, ProducerRecord<K, V> producerRecord) {
        if (kafkaTemplate == null) {
            throw new IllegalStateException("""
                    Kafka message send failed. A KafkaTemplate is missing from your Spring application context.
                    To fix this, define a KafkaTemplate<KEY, VALUE> bean in your Spring configuration.
                    Use GenericRecord for Avro or String for JSON as KEY and VALUE types.""");
        }
        CompletableFuture<SendResult<K, V>> sendReturn = Methods.invokeUnchecked(
                kafkaTemplate, Methods.getMethod(KafkaTemplate.class, "send", ProducerRecord.class), producerRecord);
        return sendReturn.join();
    }
}

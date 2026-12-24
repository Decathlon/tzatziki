package com.decathlon.tzatziki.kafka;

import com.decathlon.tzatziki.utils.Lane;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.kafka.config.AbstractKafkaListenerContainerFactory;
import org.springframework.kafka.config.ContainerCustomizer;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.KafkaMessageListenerContainer;
import org.springframework.kafka.support.TopicPartitionOffset;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Connects the Kafka clients of the application to the broker of the current lane, and runs its listeners in every lane.
 */
@Slf4j
public class LaneKafkaBeanPostProcessor implements BeanPostProcessor, DisposableBean {

    private final Map<DefaultKafkaProducerFactory<?, ?>, LaneProducerFactory<?, ?>> producerFactories = Collections.synchronizedMap(new IdentityHashMap<>());
    private final Set<Object> multipliedContainers = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DefaultKafkaConsumerFactory<?, ?> consumerFactory) {
            return KafkaInterceptor.proxyOfConsumerFactory(consumerFactory);
        } else if (bean instanceof DefaultKafkaProducerFactory<?, ?> producerFactory) {
            return laneProducerFactory(producerFactory);
        } else if (bean instanceof KafkaTemplate<?, ?> template) {
            if (template.getProducerFactory() instanceof DefaultKafkaProducerFactory<?, ?> producerFactory) {
                ReflectionTestUtils.setField(template, KafkaTemplate.class, "producerFactory", laneProducerFactory(producerFactory), null);
            }
        } else if (bean instanceof KafkaAdmin admin) {
            String original = LaneBrokers.bootstrapServersOf(admin.getConfigurationProperties());
            admin.setBootstrapServersSupplier(() -> LaneBrokers.of(original));
        } else if (bean instanceof AbstractKafkaListenerContainerFactory<?, ?, ?> containerFactory) {
            runInEveryLane(containerFactory);
        } else if (bean instanceof ConcurrentMessageListenerContainer<?, ?> container) {
            runInEveryLane(container);
        } else if (bean instanceof KafkaMessageListenerContainer<?, ?>) {
            log.warn("the listener '{}' only receives the messages of the first lane, use a ConcurrentMessageListenerContainer to run it in all of them", beanName);
        }
        return bean;
    }

    private LaneProducerFactory<?, ?> laneProducerFactory(DefaultKafkaProducerFactory<?, ?> producerFactory) {
        return producerFactory instanceof LaneProducerFactory<?, ?> laneProducerFactory
                ? laneProducerFactory
                : producerFactories.computeIfAbsent(producerFactory, LaneProducerFactory::new);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void runInEveryLane(AbstractKafkaListenerContainerFactory containerFactory) {
        if (containerFactory.getConsumerFactory() instanceof DefaultKafkaConsumerFactory<?, ?> consumerFactory) {
            containerFactory.setConsumerFactory(KafkaInterceptor.proxyOfConsumerFactory(consumerFactory));
        }
        // there is no getter for the customizer the application might have configured
        ContainerCustomizer existing = (ContainerCustomizer) ReflectionTestUtils.getField(containerFactory, AbstractKafkaListenerContainerFactory.class, "containerCustomizer");
        containerFactory.setContainerCustomizer(container -> {
            if (existing != null) {
                existing.configure(container);
            }
            if (container instanceof ConcurrentMessageListenerContainer<?, ?> concurrentContainer) {
                runInEveryLane(concurrentContainer);
            }
        });
    }

    /**
     * The container creates as many consumers as its concurrency, and {@link LaneConsumers} spreads them over the lanes.
     */
    private void runInEveryLane(ConcurrentMessageListenerContainer<?, ?> container) {
        if (!multipliedContainers.add(container)) {
            return;
        }
        TopicPartitionOffset[] partitions = container.getContainerProperties().getTopicPartitions();
        if (partitions == null) {
            container.setConcurrency(container.getConcurrency() * Lane.count());
        } else {
            // the partitions are split between the consumers, so each lane has to be given all of them
            TopicPartitionOffset[] partitionsOfAllLanes = Stream.generate(() -> partitions)
                    .limit(Lane.count())
                    .flatMap(Arrays::stream)
                    .toArray(TopicPartitionOffset[]::new);
            ReflectionTestUtils.setField(container.getContainerProperties(), "topicPartitions", partitionsOfAllLanes);
            container.setConcurrency(Lane.count());
        }
    }

    @Override
    public void destroy() {
        producerFactories.values().forEach(LaneProducerFactory::destroy);
    }
}

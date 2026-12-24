package com.decathlon.tzatziki.kafka;

import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KafkaInterceptorTest {

    @ParameterizedTest
    @CsvSource({
            "100000, 1000, 100",
            "100000, 20, 20",
            "1, 1000, 1000"
    })
    void capsTheFetchDelayOfTheConsumersWaitingForLargeBatches(String minBytes, String maxWait, String expectedMaxWait) throws Throwable {
        assertThat(fetchWaitOf(Map.of("fetch.min.bytes", minBytes, "fetch.max.wait.ms", maxWait))).hasToString(expectedMaxWait);
    }

    @Test
    void capsTheDefaultFetchDelay() throws Throwable {
        assertThat(fetchWaitOf(Map.of("fetch.min.bytes", 100000))).isEqualTo(100);
    }

    private static Object fetchWaitOf(Map<String, Object> configs) throws Throwable {
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.proceed()).thenReturn(new DefaultKafkaConsumerFactory<>(configs));
        ConsumerFactory<?, ?> consumerFactory = (ConsumerFactory<?, ?>) new KafkaInterceptor().beanCreation(joinPoint);
        return consumerFactory.getConfigurationProperties().get("fetch.max.wait.ms");
    }
}

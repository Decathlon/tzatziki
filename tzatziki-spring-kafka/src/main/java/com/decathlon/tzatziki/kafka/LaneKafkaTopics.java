package com.decathlon.tzatziki.kafka;

import com.decathlon.tzatziki.utils.Lane;
import lombok.AllArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Creates the topics declared by the application in the broker of every lane, before the listeners are started.
 */
@AllArgsConstructor
public class LaneKafkaTopics implements SmartInitializingSingleton {

    private final ObjectProvider<KafkaAdmin> admins;

    @Override
    public void afterSingletonsInstantiated() {
        admins.stream()
                .filter(admin -> Boolean.TRUE.equals(ReflectionTestUtils.getField(admin, KafkaAdmin.class, "autoCreate")))
                .forEach(admin -> {
                    for (int lane = 1; lane <= Lane.count(); lane++) {
                        try (Lane.Binding ignored = Lane.bind(lane)) {
                            admin.initialize();
                        }
                    }
                });
    }
}

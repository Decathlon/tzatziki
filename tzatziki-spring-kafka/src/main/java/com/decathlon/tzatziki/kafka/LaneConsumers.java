package com.decathlon.tzatziki.kafka;

import com.decathlon.tzatziki.utils.Lane;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chooses the lane of the consumers created by a factory, which are connected to the broker of their lane.
 */
class LaneConsumers {

    private static final Pattern CHILD_CONTAINER = Pattern.compile("-(\\d+)");
    private static final String LISTENER_CONTAINER = "org.springframework.kafka.listener.KafkaMessageListenerContainer";

    private volatile boolean usedByScenarios;

    LaneConsumers(DefaultKafkaConsumerFactory<?, ?> consumerFactory) {
        String original = LaneBrokers.bootstrapServersOf(consumerFactory.getConfigurationProperties());
        consumerFactory.setBootstrapServersSupplier(() -> LaneBrokers.of(original));
    }

    /**
     * @param args the arguments of the createConsumer method
     */
    int laneOf(Object[] args) {
        if (isCalledByListenerContainer()) {
            return laneOfChildContainer(args != null && args.length > 2 ? args[2] : null);
        }
        if (Lane.isBound()) {
            usedByScenarios = true;
        } else if (usedByScenarios) {
            throw LaneBrokers.noScenario("a Kafka consumer was created");
        }
        return Lane.current();
    }

    /**
     * The concurrency of the listeners is multiplied by the number of lanes, see {@link LaneKafkaBeanPostProcessor}.
     */
    private static int laneOfChildContainer(Object clientIdSuffix) {
        Matcher matcher = CHILD_CONTAINER.matcher(String.valueOf(clientIdSuffix));
        return matcher.matches() ? laneOfChildContainer(Integer.parseInt(matcher.group(1))) : 1;
    }

    static int laneOfChildContainer(int index) {
        return index % Lane.count() + 1;
    }

    private static boolean isCalledByListenerContainer() {
        return StackWalker.getInstance().walk(frames -> frames.anyMatch(frame ->
                frame.getClassName().startsWith(LISTENER_CONTAINER) && "<init>".equals(frame.getMethodName())));
    }
}
